# AID Studio 开源版与在线版差异对照

> 整理日期：2026-11-29。依据仓库：https://github.com/shijue-aid/aid-studio （MIT 协议），本地克隆位于 `/home/xjc/work/aid-studio`（版本 v3.0.2，见 `aid-admin/src/main/resources/application.yml` 中 `aid.upgrade.current-version: 3.0.2`）。
>
> 在线托管版：https://www.aidstudio.com.cn/ （官方运营，积分计费）。

## 一句话结论

**两版跑的是同一套代码**：开源版 = 自托管（Docker / systemd 一键装到自己服务器）+ 自带管理后台（模型、计费、Agent、Skill、计算节点全可配）+ 计费规则自己定 + 模型供应商自己接（预置 11 家供应商目录但 API Key 全部为空，需填自己的 Key）；在线版 = 官方托管运维 + 积分充值付费 + 内置可用模型，开箱即用但数据、提示词改动权和成本控制权都在官方侧。线上每个 AI 按钮（资产提取、分镜提取、图/视频提示词、配音等）背后的系统提示词，全部随开源仓发布于 `sql/aid-init.sql` 的 `aid_agent` 表——详见同目录《AID_Studio_线上AI提示词汇编.md》。

## 差异对照表

| 维度 | 开源自托管版 | 在线托管版（aidstudio.com.cn） |
|---|---|---|
| **部署方式** | 自己的服务器上一键安装：`deploy/aid.sh` 统一脚本，Docker（推荐）或手动 systemd + Nginx，最低 2核4G/40G；数据目录默认 `/data/aid`。见 `deploy/README.md` | 无需部署，浏览器访问官网即用，官方负责服务器、中间件与运维 |
| **数据归属** | 全部数据在自己机器：MySQL 数据、上传文件 `uploadPath/` 与私有归档 `uploadPath-private/`、日志、备份（`deploy/README.md`「目录说明」）。剧本、角色、分镜不出自己的环境（只出站到你自己配置的模型供应商 API） | 创作数据存官方云端，依赖官方的存储与隐私约定 |
| **模型供应商** | 预置 11 家供应商目录（`sql/aid-init.sql` `aid_ai_provider` 表）：阿里百炼 dashscope、火山方舟 volcengine、即梦 jimeng、Google Gemini、OpenAI、豆包语音合成 volcengine_tts、MiniMax、Agnes、Vidu、DeepSeek、可灵 Kling；44+ 条模型记录（`aid_ai_model`，含豆包 Seed、万相、Qwen 系列协议与路径），**但 `api_key` 字段全部为空串**——必须在管理后台「配置中心 → 模型与计费 → 模型管理」填自己的 Key、核对计费后启用（`README.zh-CN.md`「第一个漫剧项目」第 1 步） | 官方已接好模型并承担供应商账户，用户不接触 API Key，直接选用线上提供的模型 |
| **计费方式** | 计费引擎内置但定价自定：模型表带 `cost_credits`（官方原价/元）与 `billing_multiplier`（倍率，1.00=不加价），支持 FIXED/SKU 与 TOKEN/按张/按秒计量，三阶段「预冻结→结算→退回」（`doc/公开Provider接入指南.md`「复用统一任务、计费、回调、重试和失败补偿」）。C 端余额、充值套餐、支付订单、邀请返利表均已内置（`sql/aid-init.sql` 的 `aid_balance_log`、`aid_recharge_package`、`aid_pay_order`、`aid_invite_*`；管理后台 `frontend/admin/src/views/aid/` 下 `balancelog`、`rechargepackage`、`payorder`、`inviterebate`）——**可以定价为 0（纯自用），也可以像官方一样卖积分** | 官方统一定价的积分制，充值购买积分（用户当前持有 100 积分体验额度），按线上倍率扣减 |
| **登录体系** | 自带完整用户体系：Web 端注册/登录、微信扫码绑定（`frontend/web/components/account/AccountSettingsSections.tsx`「微信扫码绑定」；`aid-admin/src/main/resources/application.yml` 豁免路径含 `/auth/wechat/**`）、邀请码邀请（`frontend/web/app/login/page.tsx` 读取 invite 参数；后端 `aid_invite_code` 表）。另有面向**站长**的 TokenDance 账户 OAuth（`application.yml` `aid.tokendance`，App URL 固定为 aidstudio.com.cn）——用于授权官方模型目录与官方余额充值，属供应商接入通道而非 C 端登录（`deliverables/tokendance-integration.md`） | 官方账号体系一键登录，与官方积分账户绑定 |
| **升级方式** | 自助升级：后台「一键在线升级」或 `sudo aid update`，内置 aid-updater 升级器（Go，源码在 `deploy/updater/`），签名版本清单校验、升级前完整备份、增量 SQL、可回退（`deploy/README.md`「使用最新远程脚本更新」「自动化的安全边界」） | 官方统一升级，用户无感，新功能即时可用 |
| **案例广场** | 功能完整内置：成片/画布可提交审核、通过后公开展示（`README.zh-CN.md`「功能特性」）；Web 端 `frontend/web/app/case/`、`frontend/web/components/canvas/CanvasPublicationGallery.tsx`；发布素材存本地 `uploadPath-private/canvas-publication/`（`deploy/README.md`）。自托管实例的案例广场只收录你自己站点的内容，与官方广场不互通 | 官方运营的公共案例广场，可浏览全部用户公开作品 |
| **内容审核** | 自带审核工作台：管理后台 `frontend/admin/src/views/aid/` 下 `audit`（项目/剧集审核）、`canvasAudit`（画布审核）、`publishmanage`（发布管理）；审核数据表含「审核动作（1提交/2通过/3驳回）、审核意见」等字段（`sql/aid-init.sql` 约 1048-1115 行）。审核流程自己执行 | 官方审核团队执行平台审核与合规把关 |
| **资源包** | 官方示例图片/音频/视频资产包单独分发，首次安装可选导入（SHA-256 全量校验；`deploy/README.md`「导入官方资源包」，下载入口见官网/Release）；云存储用户按存储配置手动上传 | 官方素材直接可用，无需导入 |
| **成本结构** | ① 服务器成本（2核4G 起）＋ ② 模型 API 按官方原价付给各厂商（倍率默认 1.00 不加价），或通过 TokenDance 授权用官方人民币余额按原价调用（`deliverables/tokendance-integration.md`「本地目录与费用」：目录快照 82 个模型、141 个模型-协议组合均生成成本 SKU，首次导入默认停用、站长核验后启用）；无平台抽成 | 按官方积分定价消费（积分单价含平台服务与模型成本），无需自备服务器，但单价由官方定 |

### 共同点（不构成差异）

- 同一套前后端代码：Java 服务端 + `frontend/web/`（Next.js 创作端）+ `frontend/admin/`（React 管理后台），统一版本标签发布（`README.zh-CN.md`「公开源码目录」）。
- 同一套创作工作台能力：流程化创作、无限画布、导演台、3D 预演台（`README.zh-CN.md`「核心能力」）。
- 同一套 AI 提示词基线：`sql/aid-init.sql` 的 `aid_agent` 表（25 条内置智能体）+ `aid-interface/aid-interface-main/src/main/resources/skills/` 的技能包（详见文档2）。
- 官方文档明确「内置智能体以初始化脚本 `sql/aid-init.sql` 中的 `aid_agent` 数据为运行基线」（`doc/提示词开发指南.md`「当前运行契约」），即线上按钮背后的提示词与开源仓内容一致。

## 依据文件索引

| 结论 | 仓库内依据 |
|---|---|
| 部署方式 / 目录结构 / 硬件要求 / 备份回滚 | `deploy/README.md`、`deploy/aid.sh`、`deploy/docker/docker-compose.yml` |
| 数据目录与私有归档 | `deploy/README.md`（`/data/aid`、`uploadPath-private/canvas-publication/`） |
| 供应商目录与空 API Key | `sql/aid-init.sql` `aid_ai_provider`（389 行起，`api_key` 列全为 `''`） |
| 模型目录与计费倍率 | `sql/aid-init.sql` `aid_ai_model`（160 行起，`cost_credits`、`billing_multiplier`、`protocol` 列） |
| 能力键与智能体路由 | `sql/aid-init.sql` `aid_ai_model_func_config`（289 行起，31 个 func_code）、`aid_gen_agent_pool`（1683 行起，160 条 economy/performance 策略路由） |
| 提示词存放与运行契约 | `doc/提示词开发指南.md`、`sql/aid-init.sql` `aid_agent`（40 行建表，66 行起数据） |
| 计费三阶段 / Provider 协议接入 | `doc/公开Provider接入指南.md` |
| TokenDance 站长授权与官方余额 | `aid-admin/src/main/resources/application.yml`（`aid.tokendance`）、`deliverables/tokendance-integration.md` |
| 后台可配置项（模型/计费/Agent/Skill/计算节点） | `frontend/admin/src/views/aid/`（`aimanage`、`funcconfig`、`genagentpool`、`skill`、`compute`、`promptlib`、`runtimeAgent`、`modelmonitor` 等）、`frontend/admin/src/views/aidconfig/` |
| 登录 / 微信 / 邀请 | `frontend/web/app/login/page.tsx`、`frontend/web/components/account/AccountSettingsSections.tsx`、`application.yml`（`/auth/wechat/**`）、`sql/aid-init.sql`（`aid_invite_code` 等） |
| 升级机制 | `deploy/README.md`、`deploy/updater/`、`deploy/aid-updater.service` |
| 案例与审核 | `frontend/web/app/case/`、`frontend/admin/src/views/aid/audit|canvasAudit|publishmanage`、`README.zh-CN.md`「案例广场」 |

## 对《席方平》项目的落地建议

结合项目现状：已有 **doubao-autogen 本地自出图/出片管线**（豆包网页驱动，本地 HTTP API），以及 **100 积分的在线版体验额度**。

**1. 用 100 积分在线版做「提示词与分镜验证」，不当量产管线。**
线上版与开源版同一套提示词基线，先用在线额度把《席方平》跑一遍完整链路（剧本导入 → 角色提取 `main_character_extract` → 场景/道具提取 → 形态提示词 → 分镜脚本 `main_storyboard_script` → 分镜图提示词 `main_storyboard_stylist` → 视频提示词），重点**抄走中间产物**：资产档案 JSON、分镜脚本 21 字段、每镜的视频提示词。这些文本本身就能直接喂给 doubao-autogen 的 T2I/I2V 接口，100 积分买到的是一套经过调校的提示词模板输出，性价比最高。

**2. 自托管版接自己的豆包模型，走两条路。**
- **路 A（零开发，推荐先试）**：AID 预置的「火山方舟 volcengine」供应商正是豆包家族的官方 API 通道，`aid_ai_model` 目录里已带 `doubao-seed-2.0-pro`、`doubao-seedream-5-0-pro` 等模型记录。在管理后台填火山方舟 API Key（按官方原价计费，倍率可保持 1.00），即可用标准 API 方式跑豆包出图/出片，行为与 doubao-autogen 同源但走正规计费通道。
- **路 B（复用 doubao-autogen，需适配）**：doubao-autogen 是自建的本地 HTTP 服务，不是标准供应商协议。按 `doc/公开Provider接入指南.md`：若能把它包装成「提交后返回 task_id、再按任务查询」的异步图片/视频协议，可直接用通用 `ConfigurableAsyncImageProviderClient` / `ConfigurableAsyncVideoProviderClient`（协议化配置，不写代码）；若请求/鉴权/状态机对不上，才需要新写一个 Spring `@Component` 的 `*ProviderClient`，并复用统一的 `aid_media_task` 任务表与「预冻结→结算→退回」计费，不得另起平行任务表。文本模型走 `openai-compatible-text` 通用协议即可。

**3. 数据与成本考量。**
《席方平》剧本、角色设定属于项目核心资产——自托管版数据全部落在自己服务器（`/data/aid`），且提示词可在后台「智能体开发」按上美影风格自行微调（改语气与业务规则，不动输入占位符/输出结构/协议标记，见 `doc/提示词开发指南.md`「通用硬性规则」）。成本上，自托管 = 服务器 + 厂商 API 原价（或 TokenDance 官方余额），跑量后通常优于积分价；在线版 100 积分仅够小规模验证。

**4. 建议组合打法。**
线上版（100 积分）验证链路产出模板 → 自托管版 + 火山方舟 Key（路 A）承接量产 → doubao-autogen 作为免费补充出图通道（路 B 视精力适配）。两版提示词同源，线上调好的分镜效果在自托管版可直接复现。
