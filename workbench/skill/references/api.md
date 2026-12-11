# AID Studio 本地版 HTTP 接口参考（实测于开源版 aid-admin.jar）

所有请求 BaseURL `http://127.0.0.1:18080`，除登录/上传外请求体均为 JSON，需请求头 `Authorization: Bearer <token>`。
响应统一外壳：`{code, msg, data}`（`code=200` 成功；列表类接口用 `rows`/`total` 分页外壳）。

## 认证
| 接口 | 方法 | 说明 |
|---|---|---|
| `/login` | POST | `{username, password}` → `data.token`。本地默认 admin/admin123 |

## 步骤状态机（关键门禁）
| 接口 | 方法 | 请求 | 出参 |
|---|---|---|---|
| `/api/user/step/status` | POST | `{projectId, episodeId?}` | `{currentStep, steps:[{step,name,status}]}` |
| `/api/user/step/advance` | POST | `{projectId, episodeId?, completedStep}` | 新状态 |

步骤：1项目配置 → 2剧本创作 → 3素材准备 → 4分镜设计 → 5视频生成 → 6音画同步 → 7成品预览。
分镜创建前必须 `completedStep:3`（素材准备完成），否则 `code:500 msg:"请先完成素材准备"`。

## 项目
| 接口 | 方法 | 说明 |
|---|---|---|
| `/api/user/project/create` | POST | 建项目 |
| `/api/user/project/detail` | POST | `{projectId}` → 含 episodeId |
| `/api/user/project/list` | POST | 我的作品列表 |
| `/api/user/project/update` / `delete` / `copy` | POST | 改名/删/克隆 |

## 剧本
| 接口 | 方法 | 说明 |
|---|---|---|
| `/api/user/script/save` | POST | 保存剧本文本 |
| `/api/user/script/upload` | POST | 上传剧本文档 |
| `/api/user/script/detailByProject` | POST | `{projectId, episodeId}` |
| `/api/user/script/auto` | POST | ⚠️ AI 生成，勿免费环境调用 |
| `/api/user/script/split/preview` / `split/confirm` | POST | 剧本拆集预览/确认 |

## 素材（RPS = 角色/场景/道具）
| 接口 | 方法 | 请求要点 |
|---|---|---|
| `/api/user/asset/rps/create` | POST | `{projectId, episodeId, name, assetType}`；assetType ∈ `character\|scene\|prop` → `data.id` |
| `/api/user/asset/rps/list` | POST | `{projectId, episodeId, assetType?, isUse?}` |
| `/api/user/asset/rps/update-main` | POST | `{id, name?, introduction?}`；角色另有 gender/occupation/visualKeywords[] 等；场景/道具可加 `summary`。**`introduction` 即 UI「简介」字段（仅保存写的就是它）** |
| `/api/user/asset/rps/form/create` | POST | 挂图：`{projectId, episodeId, assetId, imageUrl, name?, sourceType:"upload"}` → formId |
| `/api/user/asset/rps/form-image/create` | POST | `{formId, imageUrl, sourceType:"upload", asInUse?}` 追加形态图 |
| `/api/user/asset/rps/delete` | POST | `{id}` 或 `{ids:[...]}`（≤50） |
| `/api/user/oss/upload` | POST multipart | 字段名 `files`（可多个）→ `data[0].url` |
| `/api/user/asset/extract/*` | POST | ⚠️ AI 提取（在线版收 262 积分那个），免费环境勿调 |

## 分镜
| 接口 | 方法 | 请求要点 |
|---|---|---|
| `/api/user/storyboard/create` | POST | `{projectId, episodeId?, title?}` → `data.id`（受步骤门禁） |
| `/api/user/storyboard/update` | POST | `{id, title?, storyScript?, dialogueText?, sortOrder?}` |
| `/api/user/storyboard/list` | POST | `{projectId, episodeId}` |
| `/api/user/storyboard/delete` | POST | `{ids:[...]}`（≤200） |
| `/api/user/storyboard/generate/*` | POST | ⚠️ 全部是 AI 生成（图/视频/配音/口型），需模型 key |

## 生成类接口（本地需先配 key，勿盲目调用）
`/api/user/storyboard/generate/image|video|audio|dubbing|...`、`/api/user/asset/extract/parallel` 等。
本地版模型供应商配置在管理后台（预置火山方舟等 11 家，key 默认全空）。

## 实测坑位
1. 分镜创建被步骤门禁拦截时报错信息只有「请先完成素材准备」，先 advance 再建。
2. 前端列表接口有 450ms 去重缓存——脚本直连后端无此问题。
3. 中断的浏览器自动化会在库里留下「角色N: xxx」半成品条目，重建前先 list 清理。
4. `update-main` 的 `availableSlots` 是 JSON 数组**字符串**（`'["位置1"]'`），而 `update-form` 里同名字段是数组——别混。
