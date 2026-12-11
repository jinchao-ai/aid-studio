# AID Studio 完整使用教程（本地部署实操版）

> 以《席方平》E01 为完整案例，覆盖：本地部署 → 剧本成片全流程 → HTTP 自动化 → 模型配置。
> 配套文档：[开源版与在线版差异对照](AID_Studio_开源版与在线版差异对照.md)、[线上AI提示词汇编](AID_Studio_线上AI提示词汇编.md)
> 实操环境：ARM64 Linux，2026-11-29 全程验证通过。

---

## 一、AID Studio 是什么

「剧本成片」AI 漫剧生产工具：导入剧本 → 提取/建立角色场景道具资产 → 生成分镜 → AI 生图生视频 → 配音音画同步 → 成片。

两种形态：

| | 在线版 aidstudio.com.cn | 开源本地版（github aid-studio） |
|---|---|---|
| 计费 | 积分制（AI 按钮全收费） | 免费（自带 key 才跑 AI） |
| 资产 | 可 AI 提取也可手动建 | 同左 |
| 自动化 | 仅浏览器操作 | **全套 HTTP API**（本文档核心） |
| 登录 | 微信扫码 | 账密 admin/admin123 |

**核心结论：建库类操作（项目/剧本/素材/分镜）两版都免费；只有 generate/extract 类按钮花钱（在线版）/要 key（本地版）。**

---

## 二、本地部署实操记录（ARM64）

### 2.1 架构

```
浏览器 → Next.js 前端 (:3000, NEXT_PROXY_TARGET) → Spring Boot 后端 (:18080)
                                                      ├─ MySQL 5.7 (aid-dev-mysql, 库 aid_test)
                                                      └─ Redis (aid-dev-redis)
```

### 2.2 部署步骤（已验证命令摘要）

```bash
# 1. 克隆（GitHub 直连失败时走镜像）
git clone https://gh-proxy.com/https://github.com/<org>/aid-studio.git ~/work/aid-studio

# 2. 中间件（deploy/docker，注意先手动建网络避免地址池耗尽）
docker network create --subnet 10.13.0.0/24 docker_default
cd ~/work/aid-studio/deploy/docker && docker compose up -d
# 容器：aid-dev-mysql / aid-dev-redis；种子数据（智能体提示词、技能包）自动装载

# 3. 后端（ARM 机器无官方镜像时用 maven 镜像挂 jar 跑）
mvn -pl aid-admin -am package -DskipTests
docker run -d --name aid-server-dev --network docker_default -p 18080:8080 \
  -v ~/work/aid-studio/aid-admin/target/aid-admin.jar:/app.jar \
  -e DB_HOST=aid-dev-mysql -e DB_NAME=aid_test \
  -e DB_USERNAME=root -e DB_PASSWORD=$(source deploy/docker/.middleware.env; echo $DB_PASSWORD) \
  -e REDIS_HOST=aid-dev-redis maven:3.9-temurin-17 \
  java -jar /app.jar

# 4. 前端（Node 必须 >= 20，本机用 ~/tools/node-v22）
export PATH=~/tools/node-v22.22.0-linux-arm64/bin:$PATH
cd frontend/web
echo 'NEXT_PROXY_TARGET=http://127.0.0.1:18080' > .env.local
npm install && npm run dev   # → http://localhost:3000
```

### 2.3 验证

- 前端：http://localhost:3000 ，登录 `admin / admin123`（用户菜单显示 aid ID）
- 后端：`curl -X POST http://127.0.0.1:18080/login -H 'Content-Type: application/json' -d '{"username":"admin","password":"admin123"}'` 返回 token
- 非致命警告：skill 校验和告警可忽略

---

## 三、剧本成片 7 步流程与门禁

项目是**严格步骤状态机**，后续接口/页面会校验前置步骤：

```
1 项目配置 → 2 剧本创作 → 3 素材准备 → 4 分镜设计 → 5 视频生成 → 6 音画同步 → 7 成品预览
```

查询/推进：`POST /api/user/step/status`、`POST /api/user/step/advance {completedStep:N}`。
**最常见报错**「请先完成素材准备」= 步骤 3 未标记完成就建分镜。

### 步骤 1：项目配置
首页「剧本成片」入口 → 粘贴/导入剧本 → 选风格（国风选「水墨国风」）→ 选比例（短剧 9:16）→ 命名。
✅ 最佳实践：命名在创建后于项目页改，项目配置本身就是免费的。

### 步骤 2：剧本创作
编辑器确认剧本文本 → 点「下一步」（仅保存，无 AI 消耗）。需要拆集用「导入剧本(单集)」。
✅ 最佳实践：本地版直接 HTTP 存（`/api/user/script/save`），文本用 TXT 纯文本最稳。

### 步骤 3：素材准备（本项目核心工序）
三个标签页：场景 / 角色 / 道具。每条素材 = **改名称 → 写设定简介 → 「仅保存」→ 图片导入**。

**关键规则（在线版血泪经验，本地版同样适用）：**
- 「仅保存」免费且持久化简介 ✅
- ❌ 不要点「保存并更新XX图」「自动生成」「开始提取」——全是 AI 消耗
- 角色简介只写**身份/外貌锚点**（年龄段+服装+体貌+气质），别写剧情
- 场景命名规范 `地点_时间`（如 席家小院_早晨），简介写光线和氛围
- 资产图用**工作区已有定妆图**上传（图片导入），保持角色一致性，不要 AI 重新生成

### 步骤 4：分镜设计
免费路径 = 手动添加分镜：标题 + storyScript（场景/景别/运镜/画面/音效）+ dialogueText（台词）+ sortOrder（序号）。
✅ 最佳实践：
- 每镜四要素写全：场景（引用素材名）+ 景别/运镜 + 画面动作 + 音效；台词单独字段
- 单集 8~12 镜节奏最佳；关键转折放特写镜
- 前置：素材准备必须先标记完成，否则报「请先完成素材准备」

### 步骤 5~7：视频生成 / 音画同步 / 成品预览
全部是 AI 环节。本地版需先在**管理后台配模型供应商 API key**（预置火山方舟等 11 家，key 默认全空）；在线版按积分扣费。建库阶段不做这些。

---

## 四、席方平 E01 完整案例（已落地，本地版 projectId=1）

### 4.1 素材库（10 条，全部手动建+挂已有定妆图）

| 类型 | 名称 | 简介（身份/外貌锚点） | 定妆图 |
|---|---|---|---|
| 角色 | 席方平 | 书生，20岁上下，青灰布衫束发，眉目倔强，眼神里有股不服输的狠劲，面容清瘦 | characters/席方平_闭嘴正面母版_v2_干净.jpg |
| 角色 | 席廉 | 席方平之父，阳间商人，五十岁上下，蓄短须，穿深褐商袍，体态微胖，神色愁苦谦卑 | characters/席廉_阳间商人母版_v3.jpg |
| 角色 | 羊某 | 豪绅，六十岁上下，锦缎富袍，三角眼，面皮白净带笑里藏奸，手指上戴玉扳指 | characters/羊某_豪绅_母版_v1.jpg |
| 角色 | 算盘精 | 阴司账房小吏，瘦削尖脸，着皂色吏服，袖口磨亮，指节细长拨算珠极快，眼神精明刻薄 | characters/算盘精_账房_母版_v2.jpg |
| 角色 | 铁头 | 羊家护院打手，魁梧壮汉，短打劲装，横肉脸，剃青头皮，拳大如钵，神情凶悍 | characters/铁头_护院_母版_v3.jpg |
| 角色 | 流浪狗 | 瘦骨嶙峋的黄色流浪狗，毛色杂乱，肋骨隐现，眼睛却亮而有灵性，尾常夹紧 | characters/哮天犬_流浪狗形_母版_v1.jpg |
| 场景 | 席家小院_早晨 | 清晨的北方农家小院，土墙茅檐，院中石桌石凳，晨雾未散，光线青灰偏冷 | engine/downloads/xi-fangping/…席家小院_定妆_v2.jpg |
| 场景 | 羊家大院_上午 | 上午的豪绅宅院，青砖高墙，朱门石狮，廊下挂灯笼，光线明亮却透着森然 | …羊家大院_定妆_v1.jpg |
| 道具 | 胡饼 | 表面撒芝麻的圆形烤饼，边缘微焦，用粗纸包着，席家父子赶路充干的粮 | …道具_胡饼_定妆_v1.jpg |
| 道具 | 算盘 | 旧油梨木算盘，算珠油亮包浆，边角磨损，账房拨弄人命账的凶器 | …道具_来喜算盘_定妆_v2.jpg |

（图根目录：`dramas/xi-fangping/characters/` 与 `engine/downloads/xi-fangping/`）
注：原剧本中「算盘精袖中小册」无定妆图，该特写已省略（S06 改为算盘珠特写）。

### 4.2 分镜（9 镜，免费手动路径）

| # | 标题 | 场景 | 景别/运镜 | 台词 |
|---|---|---|---|---|
| 1 | S01_晨雾对账 | 席家小院_早晨 | 全景推近中景；缓推 | 席廉："多收一文，寝食难安。我得亲手给羊家送回去。" |
| 2 | S02_读倦掰饼 | 席家小院_早晨 | 中景；固定 | — |
| 3 | S03_墙根喂狗 | 席家小院_早晨 | 中景转近景；随人物下降 | 席方平："你也一文不欠人。" |
| 4 | S04_羊家报账 | 羊家大院_上午 | 大全景；横移 | 算盘精："东家，席家那笔烂账，早清了。" |
| 5 | S05_扳指定计 | 羊家大院_上午 | 近景特写；缓推 | 羊某："当年他替一个被咱们逼死的佃户，顶撞过我。老实人，最碍眼。" |
| 6 | S06_毒计成形 | 羊家大院_上午 | 特写转近景；算盘珠切面部 | 算盘精："那便让他，变不成老实人。" |
| 7 | S07_巷口引路 | 席家小院_早晨 | 全景；侧面跟拍 | — |
| 8 | S08_目送背影 | 席家小院_早晨 | 中景转远景；视角拉远 | — |
| 9 | S09_瘦狗停步 | 席家小院_早晨 | 近景；低机位固定 | — |

每镜完整画面/音效描述存于分镜 storyScript 字段（源稿：/tmp/aid-E01-storyboard.md）。

---

## 五、HTTP 自动化（本地版推荐方式）

本地版无需浏览器，直接 HTTP。项目内已沉淀 skill：`.trae/skills/aid-studio-http-workflow/`

```bash
# 盘点现状（只读）
python3 .trae/skills/aid-studio-http-workflow/scripts/aid_flow.py --check

# 批量重建（素材+分镜），spec 格式见脚本头注释
python3 .trae/skills/aid-studio-http-workflow/scripts/aid_flow.py --spec my_spec.json
```

核心接口序列（完整表见 skill 的 references/api.md）：

```
POST /login                                  → token
POST /api/user/project/create                → projectId
POST /api/user/script/save                   → 存剧本
POST /api/user/asset/rps/create              → assetId（assetType: character|scene|prop）
POST /api/user/asset/rps/update-main         → 写简介（introduction 字段）
POST /api/user/oss/upload (multipart files)  → imageUrl
POST /api/user/asset/rps/form/create         → 挂图
POST /api/user/step/advance {completedStep}  → 推门禁
POST /api/user/storyboard/create             → 分镜 id
POST /api/user/storyboard/update             → 写内容（storyScript/dialogueText/sortOrder）
```

**免费红线：只调 create/update/upload/delete/advance/list 类接口；generate/* 与 extract/* 一律不碰。**

---

## 六、启用 AI 生成：接入本地出片引擎（已落地）

本地版不配厂商 key，而是把 drama 项目已有的**出片引擎**（doubao-autogen 扩展版，Playwright 驱动豆包/即梦等网页，免费额度）通过桥接层接入为新的 provider。

### 6.1 架构

```
AID Studio 后端(:18080) --configurable-async 协议--> aid_bridge(:8010) --REST--> 出片引擎(:8000)
                                                    状态映射/产物转URL/参考图转本地路径   Playwright→豆包/即梦网页
```

### 6.2 组件

| 组件 | 说明 |
|---|---|
| `engine/aid_bridge.py` | 桥接层（FastAPI，:8010）：AID 契约 ⇄ 引擎 API。状态 done→completed、failed→failed、其余→in_progress；产物按 `downloads/<drama>/<output>.*` 定位并以 `/files/...` 相对路径返回；I2V 的 referenceImages URL 自动下载成临时文件传引擎 |
| 供应商 `doubao_engine` | base_url=http://127.0.0.1:8010，apiKey=local-bridge（占位），taskQuerySuffix=/aid/videos/generations/%s |
| 模型 `doubao-t2i` | protocol=configurable-async-image，apiSuffix=/aid/images/{operation}，extraBody={"platform":"jimeng","drama":"xi-fangping"}，免费 |
| 模型 `doubao-i2v` | protocol=configurable-async-video，apiSuffix=/aid/videos/generations，extraBody={"platform":"doubao","drama":"xi-fangping"}，免费 |

### 6.3 启动与验证

```bash
cd /home/xjc/work/ai-short-drama/engine && python3 aid_bridge.py   # 需常驻（引擎 :8000 须已启动）
curl http://127.0.0.1:8010/health                                  # {"bridge":"up","engine":"up",...}
```

平台/作品默认值可用环境变量覆盖：`AID_BRIDGE_P_T2I`（默认 jimeng）、`AID_BRIDGE_P_I2V`（默认 doubao）、`AID_BRIDGE_DRAMA`（默认 xi-fangping）。模型级覆盖：改 aid_ai_model.extra_body。

### 6.4 现实约束

- 引擎是**串行队列 + 节流**（120~300s/任务）：T2I 约 2~5 分钟；豆包 I2V 峰值 **60~90 分钟/镜**
- 豆包额度 7 天滚动窗口；额度耗尽任务留队自动换号续跑（/api/health 看 reset_in）
- AID 侧生成走 UI 时选「豆包引擎-文生图/图生视频」模型即可，计费 is_free=1 不扣积分
- 引擎有违禁词门禁，命中直接 400（会体现为 AID 任务提交失败）

> 提示词模板仍可参考[线上AI提示词汇编](AID_Studio_线上AI提示词汇编.md)；在线版备选路径见差异对照文档。

---

## 七、坑位速查

| 坑 | 解法 |
|---|---|
| 建分镜报「请先完成素材准备」 | 先 `step/advance {completedStep:3}` |
| 「保存并更新XX图」烧积分/跑 AI | 只用「仅保存」+「图片导入」 |
| ARM 机器无官方镜像 | maven 镜像挂 jar；Node 用本地 v22 |
| docker 网络地址池耗尽 | 手动 `docker network create --subnet 10.13.0.0/24` |
| GitHub 直连超时 | gh-proxy 镜像克隆 |
| 中断的自动化留「角色N」半成品 | list 后按名称清理（delete `{id}`） |
| availableSlots 字段格式 | update-main 传 JSON 数组字符串，update-form 传数组，勿混 |
| 分镜顺序乱 | 显式写 sortOrder，服务端不保证创建序 |
