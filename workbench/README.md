# AID Studio Workbench

AID Studio（开源版）本地部署与自动化的配套工作台：完整教程、HTTP 工作流 skill、本地出片引擎桥接层。以《席方平》E01 为完整案例验证通过。

> 背景：AID Studio 开源版（[shijue-aid/aid-studio](https://github.com/shijue-aid/aid-studio)）部署在本地（:18080 后端 / :3000 前端），本仓库收录围绕它的三类工作成果。

## 目录

```
docs/                     三份核心文档
  ├─ AID_Studio_完整使用教程.md          ★ 从部署到成片 7 步全流程 + 实操案例 + 坑位速查
  ├─ AID_Studio_开源版与在线版差异对照.md
  └─ AID_Studio_线上AI提示词汇编.md      25 个智能体提示词全文 + 34 技能包 + 20 条运行契约
skill/                    HTTP 工作流 skill（可拷入任意 agent 的 .trae/skills/）
  ├─ SKILL.md                           核心流程 + 步骤门禁 + 免费规则
  ├─ references/api.md                  实测接口表
  └─ scripts/aid_flow.py                盘点(--check)/批量重建(--spec)脚本
bridge/                   aid_bridge.py —— 出片引擎 ⇄ AID Studio 桥接层
```

## 快速开始

### 1. 部署 AID Studio（详见 docs/完整使用教程.md 第二章）

MySQL 5.7 + Redis（docker compose）→ Spring Boot 后端（:18080）→ Next.js 前端（:3000），管理员 `admin/admin123`。

### 2. 建库走 HTTP（免费）

拷贝 `skill/` 到 agent 技能目录，或直接用脚本：

```bash
python3 skill/scripts/aid_flow.py --check   # 盘点项目/素材/分镜现状
```

核心红线：**只调 create/update/upload/advance 类接口（全免费）；generate/extract 类接口在配置生成通道前一律不碰。**

### 3. 接入本地出片引擎（免费 AI 生成）

`bridge/aid_bridge.py` 把 Playwright 驱动豆包/即梦网页的出片引擎（免费额度）伪装成 AID 的 `configurable-async-image/video` provider：

```
AID 后端(:18080) ── configurable-async 协议 ──> aid_bridge(:8010) ── REST ──> 出片引擎(:8000)
```

```bash
# 启动桥接层（前提：出片引擎 :8000 已运行）
python3 bridge/aid_bridge.py
curl http://127.0.0.1:8010/health
```

AID 管理后台（/aid/aidprovider、/aid/aidmodel）各建一条记录即可，模型配置详见教程第六章。T2I 约 2-5 分钟/张，I2V 峰值 60-90 分钟/镜。

## 已验证能力

- 席方平 E01：剧本 + 10 条素材（挂定妆图）+ 9 分镜，全程 HTTP 2 分钟建完
- 出片闭环：提交 → done → 产物落盘 → `/files/...` URL → AID 可拉取（实测豆包通道 90 秒/张）

## License

文档与脚本按 MIT 释出；AID Studio 与出片引擎本体遵循各自上游协议。
