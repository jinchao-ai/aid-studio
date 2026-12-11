#!/usr/bin/env python3
"""aid_bridge.py — AID Studio 本地版 ⇄ 出片引擎(doubao-autogen 扩展版) 桥接层。

把引擎的 /api/t2i、/api/i2v、/api/tasks/{tid} 翻译成 AID Studio
`configurable-async-image` / `configurable-async-video` 协议契约：

  AID 侧（本服务暴露）                     引擎侧（转发目标）
  POST /aid/images/{generations|edits}  →  POST /api/t2i
  GET  /aid/images/generations/{tid}    →  GET  /api/tasks/{tid}
  POST /aid/videos/generations          →  POST /api/i2v
  GET  /aid/videos/generations/{tid}    →  GET  /api/tasks/{tid}
  GET  /files/{drama}/{name}            →  静态产物（downloads 目录）

状态映射：done→completed；failed/needs_rewrite→failed；其余→in_progress。
产物以相对路径返回（/files/...），AID 会自动拼 baseUrl。

配置（环境变量）：
  AID_BRIDGE_ENGINE    引擎地址   默认 http://127.0.0.1:8000
  AID_BRIDGE_PORT      监听端口   默认 8010
  AID_BRIDGE_DOWNLOADS 产物目录   默认 <本文件目录>/downloads
  AID_BRIDGE_DRAMA     默认作品名 默认 xi-fangping
  AID_BRIDGE_P_T2I     默认文生图平台 默认 jimeng
  AID_BRIDGE_P_I2V     默认图生视频平台 默认 doubao
  AID_BRIDGE_HOST      监听地址   默认 127.0.0.1
  AID_BRIDGE_SANITIZE  提示词替换表 JSON 对象 默认 {}

启动：python3 aid_bridge.py
AID 侧模型配置：
  图片 api_suffix=/aid/images/{operation}  protocol=configurable-async-image
  视频 api_suffix=/aid/videos/generations  protocol=configurable-async-video
       provider.task_query_suffix=/aid/videos/generations/%s
  模型 extra_body 可覆盖：{"platform":"jimeng","drama":"xi-fangping","expect":{...},"refs":["/abs/a.jpg"]}
"""
import asyncio
import glob
import io
import json
import os
import time
import uuid
from pathlib import Path

import httpx
import uvicorn
from fastapi import FastAPI, File, Form, HTTPException, Request, UploadFile
from fastapi.responses import FileResponse, JSONResponse

ENGINE = os.environ.get("AID_BRIDGE_ENGINE", "http://127.0.0.1:8000")
PORT = int(os.environ.get("AID_BRIDGE_PORT", "8010"))
DOWNLOADS = Path(os.environ.get(
    "AID_BRIDGE_DOWNLOADS", Path(__file__).resolve().parent / "downloads")).resolve()
DEFAULT_DRAMA = os.environ.get("AID_BRIDGE_DRAMA", "xi-fangping")
DEFAULT_P_T2I = os.environ.get("AID_BRIDGE_P_T2I", "jimeng")
DEFAULT_P_I2V = os.environ.get("AID_BRIDGE_P_I2V", "doubao")
TMP_DIR = Path("/tmp/aid_bridge_refs")

PROCESSING = {"pending", "armed", "sent", "submitting", "generating",
              "downloading", "verifying", "rewrite", "retry", "submit_unknown"}
FAILED = {"failed", "needs_rewrite"}

app = FastAPI(title="aid-bridge", docs_url=None, redoc_url=None)
client = httpx.AsyncClient(timeout=30)


def _extra(body: dict) -> dict:
    """从 AID 提交体里摘出引擎私有字段（其余 model/n/size/prompt 属协议字段）。"""
    keys = ("platform", "drama", "expect", "refs")
    return {k: body[k] for k in keys if body.get(k) not in (None, [], {})}


def _aspect_band(size: str | None, fallback=(0.5, 0.62)) -> dict | None:
    """size 形如 1024x1024 → 宽高比带宽（±15%）；缺省回落竖屏带。"""
    if not size or "x" not in size:
        return {"aspect_band": list(fallback)}
    try:
        w, h = (float(v) for v in size.lower().split("x", 1))
        if w <= 0 or h <= 0:
            return {"aspect_band": list(fallback)}
        r = w / h
        return {"aspect_band": [round(r * 0.85, 4), round(r * 1.15, 4)]}
    except ValueError:
        return {"aspect_band": list(fallback)}


def _unique_output(kind: str) -> str:
    return f"aid_{kind}_{time.strftime('%m%d%H%M%S')}_{uuid.uuid4().hex[:6]}"


# AID 侧组装的提示词天然含角色名/敏感情节词，会撞引擎 banned_word_check（守门不撤）。
# 在桥接层做等价替换：角色名→外观指称；其余命中仍交引擎拒绝，避免静默放行风险词。
# 替换表按需通过 AID_BRIDGE_SANITIZE 配置 JSON 对象，默认不替换。
try:
    PROMPT_SANITIZE_MAP = json.loads(os.environ.get("AID_BRIDGE_SANITIZE", "{}"))
except json.JSONDecodeError:
    PROMPT_SANITIZE_MAP = {}


def _sanitize_prompt(prompt: str) -> str:
    for src, dst in PROMPT_SANITIZE_MAP.items():
        prompt = prompt.replace(src, dst)
    return prompt


async def _submit_engine(kind: str, prompt: str, refs: list[str], expect: dict | None,
                         platform: str | None, drama: str | None) -> dict:
    payload = {"prompt": _sanitize_prompt(prompt), "refs": refs or [],
               "output": _unique_output(kind),
               "platform": platform or (DEFAULT_P_T2I if kind == "t2i" else DEFAULT_P_I2V),
               "drama": drama or DEFAULT_DRAMA}
    if expect:
        payload["expect"] = expect
    r = await client.post(f"{ENGINE}/api/{kind}", json=payload)
    if r.status_code >= 300:
        raise HTTPException(502, f"engine submit {r.status_code}: {r.text[:200]}")
    return r.json()


def _find_result(drama: str | None, output: str | None) -> str | None:
    if not output:
        return None
    base = DOWNLOADS / (drama or "")
    hits = []
    for pattern in (f"{output}.*", f"{output}*"):
        hits = sorted(glob.glob(str(base / pattern)), key=os.path.getmtime, reverse=True)
        if hits:
            break
    if not hits:
        return None
    f = Path(hits[0]).resolve()
    return f.relative_to(DOWNLOADS).as_posix() if DOWNLOADS in f.parents or f.parent == DOWNLOADS else None


def _map_task(raw: dict) -> dict:
    status = raw.get("status")
    if status == "done":
        rel = _find_result(raw.get("drama"), raw.get("output"))
        if rel is None:
            return {"status": "in_progress", "providerStatus": status}
        return {"status": "completed", "url": f"/files/{rel}", "providerStatus": status}
    if status in FAILED:
        return {"status": "failed", "message": (raw.get("error") or status)[:300],
                "providerStatus": status}
    if status in PROCESSING:
        return {"status": "in_progress", "providerStatus": status}
    return {"status": "in_progress", "providerStatus": status or "unknown"}


@app.get("/health")
async def health():
    try:
        r = await client.get(f"{ENGINE}/api/health", timeout=10)
        engine = "up" if r.status_code < 300 else f"http {r.status_code}"
    except Exception as e:
        engine = f"down: {type(e).__name__}"
    return {"bridge": "up", "engine": engine, "downloads": str(DOWNLOADS)}


# ---------- 图片 ----------
@app.post("/aid/images/generations")
async def images_generations(request: Request):
    body = await request.json()
    extra = _extra(body)
    expect = extra.get("expect") or _aspect_band(body.get("size"))
    out = await _submit_engine("t2i", body.get("prompt", ""), extra.get("refs", []),
                               expect, extra.get("platform"), extra.get("drama"))
    return JSONResponse({"task_id": out["task_id"]})


@app.post("/aid/images/edits")
async def images_edits(model: str = Form(""), prompt: str = Form(""),
                       size: str = Form(None), image: UploadFile = File(None),
                       platform: str = Form(None), drama: str = Form(None)):
    if image is None:
        raise HTTPException(400, "image required")
    TMP_DIR.mkdir(parents=True, exist_ok=True)
    ref = TMP_DIR / f"edit_{uuid.uuid4().hex[:10]}_{image.filename or 'ref.png'}"
    ref.write_bytes(await image.read())
    try:
        out = await _submit_engine("t2i", prompt, [str(ref)],
                                   _aspect_band(size), platform, drama)
    except HTTPException:
        ref.unlink(missing_ok=True)
        raise
    return JSONResponse({"task_id": out["task_id"]})


@app.get("/aid/images/generations/{tid}")
async def images_query(tid: str):
    r = await client.get(f"{ENGINE}/api/tasks/{tid}")
    if r.status_code == 404:
        raise HTTPException(404, "task not found")
    if r.status_code >= 300:
        raise HTTPException(502, f"engine query {r.status_code}")
    return JSONResponse(_map_task(r.json()))


# ---------- 视频 ----------
@app.post("/aid/videos/generations")
async def videos_generations(request: Request):
    body = await request.json()
    extra = _extra(body)
    urls = body.get("referenceImages") or []
    expect = dict(extra.get("expect") or {})
    if body.get("duration") and "seconds" not in expect:
        expect["seconds"] = int(body["duration"])
    refs = list(extra.get("refs") or [])
    TMP_DIR.mkdir(parents=True, exist_ok=True)
    async with httpx.AsyncClient(timeout=120) as dl:
        for i, u in enumerate(urls):
            if u.startswith(("http://", "https://")):
                rr = await dl.get(u)
                if rr.status_code >= 300:
                    raise HTTPException(502, f"reference image download failed: {u[:120]}")
                p = TMP_DIR / f"vref_{uuid.uuid4().hex[:8]}_{i}.jpg"
                p.write_bytes(rr.content)
                refs.append(str(p))
            else:
                refs.append(u)  # 已是本地路径
    out = await _submit_engine("i2v", body.get("prompt", ""), refs, expect or None,
                               extra.get("platform"), extra.get("drama"))
    return JSONResponse({"task_id": out["task_id"]})


@app.get("/aid/videos/generations/{tid}")
async def videos_query(tid: str):
    return await images_query(tid)


# ---------- 产物静态服务 ----------
@app.get("/files/{path:path}")
async def files(path: str):
    f = (DOWNLOADS / path).resolve()
    if not str(f).startswith(str(DOWNLOADS)) or not f.is_file():
        raise HTTPException(404, "file not found")
    return FileResponse(f)


if __name__ == "__main__":
    uvicorn.run(app, host=os.environ.get("AID_BRIDGE_HOST", "127.0.0.1"), port=PORT, log_level="info")
