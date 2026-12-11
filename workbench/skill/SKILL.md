---
name: aid-studio-http-workflow
description: 用 HTTP API 直接驱动本地部署的 AID Studio（开源版）完成剧本成片全流程——登录、建项目、传剧本、建素材、挂定妆图、推进步骤门禁、批量加分镜。Use when the user asks to 重建/批量创建 AID Studio 项目素材或分镜, or mentions 本地版 aid-studio HTTP 接口操作. Do not use for 在线版 aidstudio.com.cn（走浏览器）or AI 生图生视频环节。
---

# AID Studio 本地版 HTTP 工作流

本地版后端是 Spring Boot REST（默认 `http://127.0.0.1:18080`），前端只是调用方。所有「剧本成片」流程都可绕过浏览器用 HTTP 完成，快且可重放。完整接口与载荷见 [references/api.md](references/api.md)；可复用脚本见 [scripts/](scripts/)。

## 认证

```bash
TOKEN=$(curl -s -X POST http://127.0.0.1:18080/login \
  -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"admin123"}' | jq -r .token)
# 后续请求头：Authorization: Bearer $TOKEN
```

本地默认管理员 admin / admin123。请求体均为 JSON（除文件上传是 multipart）。

## 核心流程（7 步门禁制）

项目有严格的步骤状态机：项目配置(1)→剧本创作(2)→素材准备(3)→分镜设计(4)→视频生成(5)→音画同步(6)→成品预览(7)。
**后续接口会校验前置步骤完成**，例如素材没标记完成时创建分镜报 `{code:500, msg:"请先完成素材准备"}`。

1. **建项目**：`POST /api/user/project/create` → 得 projectId
2. **存剧本**：`POST /api/user/script/save`（projectId + 文本）
3. **建素材**（每条三步）：
   - `POST /api/user/asset/rps/create` `{projectId, episodeId, name, assetType}` → assetId；assetType ∈ `character|scene|prop`
   - `POST /api/user/asset/rps/update-main` `{id, name, introduction}` 写简介；scene/prop 可同时传 `summary`
   - 挂图两步：`POST /api/user/oss/upload`（multipart 字段名 `files`）返回 `data[0].url` → `POST /api/user/asset/rps/form/create` `{projectId, episodeId, assetId, imageUrl, name, sourceType:"upload"}`
4. **推进步骤**：`POST /api/user/step/advance` `{projectId, episodeId, completedStep:3}`。先用 `POST /api/user/step/status` 查 currentStep
5. **加分镜**：`POST /api/user/storyboard/create` `{projectId, episodeId, title}` → 分镜 id，再 `POST /api/user/storyboard/update` `{id, storyScript, dialogueText?, sortOrder}` 写内容

## 硬规则与坑

- **生成类接口已可安全使用（限本项目）**：已接入本地出片引擎 provider `doubao_engine`（模型 doubao-t2i / doubao-i2v，is_free），调用链 AID(:18080) → aid_bridge(:8010) → 出片引擎(:8000)。前提：bridge 与引擎进程都在跑（`curl :8010/health`）。bridge 代码在 `engine/aid_bridge.py`，契约细节见其文件头注释。T2I 约 2-5 分钟，I2V 峰值 60-90 分钟。
- **除上述 provider 外，不要触发其他 generate/extract 接口**——未配 key 会失败，在线版烧积分。建库类操作（create/update/upload/advance）全部免费安全。
- `introduction` 是角色/场景/道具通用的简介字段（UI 的「仅保存」就是写它）。
- 删除素材：`POST /api/user/asset/rps/delete` `{id}` 或 `{ids:[...]}`（批量≤50）。
- 分镜排序用 `sortOrder` 显式写，服务端不保证创建顺序。
- episodeId：单集项目通常为 1（建项目后从 `/api/user/project/detail` 确认）。
- 批量重建前先 `POST /api/user/asset/rps/list` 查重，避免残留重复条目。

## 使用脚本

[scripts/aid_flow.py](scripts/aid_flow.py) 封装了上述全部调用，两种用法：

```bash
# 查看现状（登录+项目/素材/分镜/步骤盘点，无写操作）
python3 scripts/aid_flow.py --check

# 按 spec 批量重建（素材+分镜），spec 格式见文件头注释
python3 scripts/aid_flow.py --spec my_spec.json
```
