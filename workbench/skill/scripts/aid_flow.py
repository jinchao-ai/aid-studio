#!/usr/bin/env python3
"""AID Studio 本地版 HTTP 工作流脚本（已实测验证）。

用法：
  python3 aid_flow.py --check                 # 只读盘点：步骤/素材/分镜
  python3 aid_flow.py --spec spec.json        # 按 spec 建素材+分镜（幂等：同名跳过）

spec.json 格式：
{
  "base": "http://127.0.0.1:18080",
  "projectId": 1,
  "episodeId": 1,
  "assets": [
    {"type": "character", "name": "席方平", "intro": "...", "image": "/abs/path.jpg"}
  ],
  "storyboards": [
    {"title": "S01_晨雾对账", "scene": "席家小院_早晨", "camera": "全景；缓推",
     "picture": "画面描述", "dialogue": "席方平：\"...\"", "sfx": "音效"}
  ]
}
spec 字段均可缺省：无 assets/storyboards 时跳过对应阶段。
可选 "advanceTo": 3 表示建完素材后把步骤推进到 completedStep=3。
"""
import argparse
import json
import sys
import urllib.request

import requests


class AidFlow:
    def __init__(self, base="http://127.0.0.1:18080", user="admin", pwd="admin123"):
        self.base = base.rstrip("/")
        self.s = requests.Session()
        r = self.s.post(f"{self.base}/login", json={"username": user, "password": pwd}, timeout=10)
        self.s.headers["Authorization"] = f"Bearer {r.json()['token']}"

    # ---------- 只读 ----------
    def step_status(self):
        return self.s.post(f"{self.base}/api/user/step/status",
                           json={"projectId": SPEC_PID, "episodeId": SPEC_EID}, timeout=10).json()["data"]

    def list_assets(self):
        r = self.s.post(f"{self.base}/api/user/asset/rps/list",
                        json={"projectId": SPEC_PID, "episodeId": SPEC_EID}, timeout=10).json()
        rows = r.get("rows") or r.get("data") or []
        if isinstance(rows, dict):
            rows = rows.get("rows") or rows.get("list") or []
        return rows

    def list_storyboards(self):
        r = self.s.post(f"{self.base}/api/user/storyboard/list",
                        json={"projectId": SPEC_PID, "episodeId": SPEC_EID}, timeout=10).json()
        data = r.get("data")
        return data if isinstance(data, list) else (data or {}).get("rows") or []

    # ---------- 写操作 ----------
    def upload(self, path):
        with open(path, "rb") as f:
            r = self.s.post(f"{self.base}/api/user/oss/upload",
                            files={"files": (path.split("/")[-1], f)}, timeout=60).json()
        data = r.get("data")
        if isinstance(data, list) and data:
            return data[0].get("url") or data[0].get("fileUrl")
        raise RuntimeError(f"upload failed: {r}")

    def create_asset(self, name, atype):
        r = self.s.post(f"{self.base}/api/user/asset/rps/create",
                        json={"projectId": SPEC_PID, "episodeId": SPEC_EID,
                              "name": name, "assetType": atype}, timeout=10).json()
        if r.get("code") != 200:
            raise RuntimeError(f"create {name}: {r}")
        return r["data"]["id"]

    def update_main(self, aid, name, intro, atype):
        body = {"id": aid, "name": name, "introduction": intro}
        if atype in ("scene", "prop"):
            body["summary"] = intro
        return self.s.post(f"{self.base}/api/user/asset/rps/update-main", json=body, timeout=10).json().get("code")

    def attach_form(self, aid, name, image_url):
        return self.s.post(f"{self.base}/api/user/asset/rps/form/create",
                           json={"projectId": SPEC_PID, "episodeId": SPEC_EID, "assetId": aid,
                                 "imageUrl": image_url, "name": name, "sourceType": "upload"},
                           timeout=10).json().get("code")

    def delete_asset(self, aid):
        return self.s.post(f"{self.base}/api/user/asset/rps/delete", json={"id": aid}, timeout=10).json().get("code")

    def advance(self, completed_step):
        return self.s.post(f"{self.base}/api/user/step/advance",
                           json={"projectId": SPEC_PID, "episodeId": SPEC_EID,
                                 "completedStep": completed_step}, timeout=10)

    def create_storyboard(self, title):
        r = self.s.post(f"{self.base}/api/user/storyboard/create",
                        json={"projectId": SPEC_PID, "episodeId": SPEC_EID, "title": title}, timeout=10).json()
        if r.get("code") != 200:
            raise RuntimeError(f"storyboard {title}: {r}")
        return r["data"]["id"]

    def update_storyboard(self, sbid, story, dialogue=None, order=None):
        body = {"id": sbid, "storyScript": story}
        if dialogue:
            body["dialogueText"] = dialogue
        if order is not None:
            body["sortOrder"] = order
        return self.s.post(f"{self.base}/api/user/storyboard/update", json=body, timeout=10).json().get("code")


SPEC_PID = 1
SPEC_EID = 1


def do_check(f):
    st = f.step_status()
    print(f"currentStep={st['currentStep']}  " + " ".join(
        f"{x['step']}:{x['name']}({x['status']})" for x in st["steps"]))
    print("assets:", sorted((a.get("assetName") or "") for a in f.list_assets()))
    sbs = sorted(f.list_storyboards(), key=lambda x: x.get("sortOrder") or 0)
    print(f"storyboards: {len(sbs)}")
    for sb in sbs:
        print(f"  {sb.get('sortOrder')} {sb.get('title')} dlg={bool(sb.get('dialogueText'))}")


def do_spec(f, spec):
    global SPEC_PID, SPEC_EID
    SPEC_PID = spec.get("projectId", 1)
    SPEC_EID = spec.get("episodeId", 1)
    existing = {(a.get("assetName") or "") for a in f.list_assets()}
    for a in spec.get("assets", []):
        if a["name"] in existing:
            print(f"[skip] asset {a['name']} 已存在")
            continue
        url = f.upload(a["image"]) if a.get("image") else None
        aid = f.create_asset(a["name"], a["type"])
        print(f"[intro] {a['name']} -> {f.update_main(aid, a['name'], a['intro'], a['type'])}")
        if url:
            print(f"[img  ] {a['name']} -> {f.attach_form(aid, a['name'], url)}")
    if spec.get("advanceTo"):
        f.advance(spec["advanceTo"])
        print(f"[step ] advanced to {spec['advanceTo']}")
    for i, sb in enumerate(spec.get("storyboards", []), 1):
        story = f"【场景】{sb['scene']}【景别/运镜】{sb['camera']}\n【画面】{sb['picture']}\n【音效】{sb['sfx']}"
        sbid = f.create_storyboard(sb["title"])
        print(f"[sb   ] {sb['title']} id={sbid} -> {f.update_storyboard(sbid, story, sb.get('dialogue'), i)}")


def main():
    global SPEC_PID, SPEC_EID
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true")
    ap.add_argument("--spec")
    ap.add_argument("--project-id", type=int, default=1)
    ap.add_argument("--episode-id", type=int, default=1)
    args = ap.parse_args()
    SPEC_PID, SPEC_EID = args.project_id, args.episode_id
    f = AidFlow()
    if args.check:
        do_check(f)
    elif args.spec:
        with open(args.spec, encoding="utf-8") as fp:
            do_spec(f, json.load(fp))


if __name__ == "__main__":
    main()
