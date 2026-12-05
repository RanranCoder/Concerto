# 协奏 Concerto · 产品宣传片

- 成片：`协奏Concerto-产品宣传片.mp4`（1920×1080 / 30fps / 62s / H.264 + AAC，含原创配乐）
- 画面全部取自仓库内真实 UI 截图（`docs/` 下各设计稿与截图），动效与字幕由 `src/index.html` 逐帧渲染，未使用任何外部素材。

## 分镜（62 秒）

| 时间 | 场景 | 内容 |
| --- | --- | --- |
| 0–4.7s | 开场 | 品牌 Logo +「协奏 Concerto · 高校学生组织智能工作台」 |
| 4.7–11.7s | 工作台 | 一周活动、排班、任务截止一屏看清；右侧列出六大能力模块 |
| 11.7–20.3s | ① 交互 | 灵思 Agent 输入需求（打字动画），光标点击发送 |
| 20.3–30.5s | ② 执行 | 检索 / 策划 / 排班 / 审查四位专家 Agent 协同推进，流式返回 |
| 30.5–38.3s | ② 执行 | 执行前变更清单与版本差异对比，光标点击「保存业务草稿」 |
| 38.3–41.7s | ③ 结果 | 执行完成回执（确认执行 / 生成成果 / 业务链接 / 执行失败统计） |
| 41.7–48.5s | ③ 结果 | 成果六宫格：任务甘特图、Word 策划书、座位表、扫码签到、活动排班、考勤中心 |
| 48.5–55.5s | 技术底座 | 前端 React 18 + TS + Vite / 后端 Java 21 + Spring Boot 4 + PostgreSQL / AI Python 多模型；实时 SSE + WebSocket；JWT 与权限治理 |
| 55.5–62s | 结尾 | 双端（桌面 + 移动）展示、品牌 Logo、Slogan「让每一次组织工作，像一场协奏。」 |

## 重新生成

```powershell
# 1. 准备素材：把 docs/ 下的 UI 截图复制到 src/assets/（文件名与 index.html 中引用一致）
# 2. 安装依赖
npm install playwright-core ffmpeg-static
# 3. 渲染帧序列（输出 frames/f_%05d.jpg）
node src/render.mjs full
# 4. 合成配乐
node src/synth.mjs
# 5. 编码
& (node -e "process.stdout.write(require('ffmpeg-static'))") -y -framerate 30 -i frames\f_%05d.jpg -i bgm.wav `
  -c:v libx264 -preset slow -crf 17 -pix_fmt yuv420p -c:a aac -b:a 192k -shortest -movflags +faststart out.mp4
```

单帧校对：`node src/render.mjs preview 26 35.2 44`（输出 `preview/t_*.jpg`）。
配乐为 `src/synth.mjs` 纯代码合成（C 大调、96 BPM、pad + 琶音 + bass + 轻鼓 + 交互音效），无版权风险，可直接修改参数重生成。

# 协奏 Concerto · 快闪宣传片（第二支）

- 成片：`协奏Concerto-快闪宣传片.mp4`（1920×1080 / 30fps / 62s / H.264 + AAC，含原创配乐）
- **不使用任何项目截图**：52 个镜头全部由 `src-flash/flash.html` 用 CSS / SVG 原生绘制（品牌蓝 `#1668DC`、青柠 `#C7F36B`、深底 `#070D1A`），快闪节奏 + 白闪转场。
- 叙事：开场 → 产品能力（活动全流程 / Word 策划书 / 甘特图 / 座位表 / 扫码签到 / 排班考勤 / 组织树 / 知识库 / 通知中心）→ ①交互 → ②执行 → ③结果 → 技术底座 → 结尾 Slogan。
- 配乐：`src-flash/synth-flash.mjs` 纯代码合成，120 BPM（每拍 0.5s，镜头切点全部落在拍点上），含切点卡点、段落重音、点击与完成音效。

## 重新生成

```powershell
npm install playwright-core ffmpeg-static @fontsource/noto-sans-sc
node src-flash/render-flash.mjs full        # 输出 frames-flash/f_%05d.jpg（1860 帧）
node src-flash/synth-flash.mjs              # 输出 bgm-flash.wav
& (node -e "process.stdout.write(require('ffmpeg-static'))") -y -framerate 30 -i frames-flash\f_%05d.jpg -i bgm-flash.wav `
  -c:v libx264 -preset slow -crf 17 -pix_fmt yuv420p -c:a aac -b:a 192k -shortest -movflags +faststart out.mp4
```

单帧校对：`node src-flash/render-flash.mjs preview 26 35.2 44`（输出 `preview-flash/t_*.jpg`）。

# 协奏 Concerto · 协奏篇（第三支，96 秒）

- 成片：`协奏Concerto-协奏篇.mp4`（1920×1080 / 30fps / 96s / H.264 + AAC，含原创配乐）
- 创意：整支片子按「一场协奏」编排 —— 序章·调音 → 第一乐章·散落的音符 → 第二乐章·指挥与六个声部 → 第三乐章·排练 → 第四乐章·演出 → 幕后·乐团编制 → 尾声。78 个镜头全部由 `src-flash2/flash2.html` 用 CSS / SVG 原生绘制，未使用任何项目截图。
- 专家 Agent 以代码为准（`AgentCatalog`）：检索 / 策划 / 文书 / 排班 / 事务 / 审查共 6 位专家，外加协调者（指挥）。
- 配乐：`src-flash2/synth-flash2.mjs` 纯代码合成，120 BPM，镜头切点全部落在拍点上。

## 重新生成

```powershell
npm install playwright-core ffmpeg-static @fontsource/noto-sans-sc
$env:HTML='flash2.html'; $env:OUT='frames-flash2'
node src-flash2/render-flash.mjs full      # 输出 frames-flash2/f_%05d.jpg（2880 帧）
node src-flash2/synth-flash2.mjs           # 输出 bgm-flash2.wav
& (node -e "process.stdout.write(require('ffmpeg-static'))") -y -framerate 30 -i frames-flash2\f_%05d.jpg -i bgm-flash2.wav `
  -c:v libx264 -preset slow -crf 17 -pix_fmt yuv420p -c:a aac -b:a 192k -shortest -movflags +faststart out.mp4
```

# 协奏 Concerto · 协奏篇 II（第四支，120 秒）

- 成片：`协奏Concerto-协奏篇2.mp4`（1920×1080 / 30fps / 120s / H.264 + AAC，含原创配乐）
- 创意：第三支的升级重制，仍按「一场协奏」编排，扩为 9 段 —— 序章·调音 → 第一乐章·散落的音符 → 第二乐章·总谱 → 第三乐章·指挥与六个声部 → 第四乐章·权限与边界 → 第五乐章·排练 → 第六乐章·演出 → 幕后·乐团编制 → 尾声。95 个镜头全部由 `src-flash3/flash3.html` 用 CSS / SVG 原生绘制，未使用任何项目截图。
- 相比第三支新增：工作台页面全景与两级推近（今日安排 / 待处理）、排班考勤完整链路（课表导入 → 无课表 → 共同空闲 → 活动排班 → 考勤中心 → 自动结算）、权限治理（角色与权限配置 / 生效流程 / 管理身份 vs 业务角色 / 核对具体操作）与 Concerto Agent 权限治理（三层防护 / 受控执行 / 权限上限）、移动端与桌面同源数据。
- 转场：重叠式转场引擎（pushL/R/U/D、zoom、zoomIn、pop、fade、wipe、wipeU、iris），切点前后各半个转场时长同时渲染两个镜头，内容随背景一起滑入；镜头内元素动画时间轴整体提前，避免「先切背景后出内容」。
- 配乐：`src-flash3/synth-flash3.mjs` 纯代码合成，120 BPM，镜头切点由 `dump-cuts.mjs` 从页面导出后自动卡点。

## 重新生成

```powershell
npm install playwright-core ffmpeg-static @fontsource/noto-sans-sc
$env:HTML='flash3.html'; $env:OUT='frames-flash3'
node src-flash3/dump-cuts.mjs              # 导出镜头切点 cuts-flash3.json
node src-flash3/render-flash.mjs full      # 输出 frames-flash3/f_%05d.jpg（3600 帧）
node src-flash3/synth-flash3.mjs           # 输出 bgm-flash3.wav
& (node -e "process.stdout.write(require('ffmpeg-static'))") -y -framerate 30 -i frames-flash3\f_%05d.jpg -i bgm-flash3.wav `
  -c:v libx264 -preset slow -crf 17 -pix_fmt yuv420p -r 30 -c:a aac -b:a 192k -shortest -movflags +faststart out.mp4
```

单帧校对：`node src-flash3/render-flash.mjs preview 19.5 43.5 70.8 113.5 119`（输出 `preview-flash/t_*.jpg`）。

## 2K 60fps 版本

- 成片：`协奏Concerto-协奏篇2-2K60.mp4`（2560×1440 / 60fps / 120s / H.264 + AAC）
- 不是 1080p30 放大：按设备像素比 1.3333 重新光栅化（文字与矢量图形原生 2K），并按 60fps 逐帧重渲，共 7200 帧。

```powershell
$env:HTML='flash3.html'; $env:OUT='frames-flash3-2k'; $env:SCALE='1.3333333333333333'; $env:FPS='60'
node src-flash3/render-flash.mjs full      # 输出 frames-flash3-2k/f_%05d.jpg（7200 帧）
& (node -e "process.stdout.write(require('ffmpeg-static'))") -y -framerate 60 -i frames-flash3-2k\f_%05d.jpg -i bgm-flash3.wav `
  -c:v libx264 -preset medium -crf 17 -pix_fmt yuv420p -r 60 -c:a aac -b:a 192k -shortest -movflags +faststart out-2k60.mp4
```

局部修正后只重渲某段帧：`node src-flash3/render-flash.mjs range <起始帧> <结束帧>`（闭区间，保留其余帧）。

# 协奏 Concerto · 协奏篇 III（第五支，180 秒）

- 成片：`协奏Concerto-协奏篇3.mp4`（1920×1080 / 30fps / 180s / H.264 + AAC，含原创配乐）
- 2K60：`协奏Concerto-协奏篇3-2K60.mp4`（2560×1440 / 60fps / 180s，按设备像素比 1.3333 重新光栅化后逐帧重渲，共 10800 帧）
- 创意：从「快闪罗列」改为**真实产品走查** —— 应用界面按真实 1440×810 设计稿原生重建，配色 / 圆角 / 阴影 / 字体栈取自 `pams-web/src/styles/tokens.css`，侧边栏 30 个导航入口按 `MainLayout.tsx` 的真实信息架构排布；外壳稳定，仅内容区交叉淡入 + 位移，镜头之间用 depth / sheet / drawer / zoomIn 等转场。36 个镜头、6 个乐章、26 处关键点击定格。
- **未使用任何项目截图**：全部画面由 `src-flash4/flash4.html` + `ui4.js` / `pages4.js` / `pages4b.js` / `pages4c.js` / `shots4.js` / `engine4.js` 用 CSS / SVG 原生绘制。
- 口径：「灵思」统一称 **Concerto Agent**；专家 6 位（检索 / 策划 / 写作 / 排班 / 事务 / 审查）；结尾 GitHub 为 `RanranCoder/Concerto` +「通用学生组织智能工作台」。
- 配乐：`src-flash4/synth-flash4.mjs` 纯代码合成，120 BPM、90 小节，Am–F–C–G；配器为弦乐群、钢琴、竖琴、圆号、定音鼓、钟琴、弦乐断奏 + 鼓组，六个乐章各换主奏乐器（钢琴 → 钢琴+断奏 → 钟琴 → 圆号 → 圆号+定音鼓 → 钢琴+钟琴）。26 处定格由 `dump-cuts4.mjs` 导出的事件自动叠加「吸入 + 点击 + 低频 + 钟琴」强调音，并在定格期间把音乐压低 3 dB。

## 分镜（180 秒）

| 时间 | 镜头 | 内容 |
| --- | --- | --- |
| 0–5s | 序 | 品牌卡：协奏 Concerto · 众智协奏，事事闭环 |
| 5–13s | 痛点 + 登录 | 群消息与文件散落的碎片 → 登录页（学号 + 密码逐字输入、点击登录） |
| 13–32s | 第一乐章 · 日常工作 | 工作台（今日安排 / 待处理 / 本周活动）→ 活动管理列表 → 打开活动详情 |
| 32–64s | 第二乐章 · 活动全流程 | 策划书 → 任务计划甘特 → 座位表 → 评分 → 现场签到（二维码刷新） |
| 64–84s | 第三乐章 · 排班考勤 | 无课表制作（批量导入课表）→ 无课表 → 用于活动排班 → 生成排班 → 考勤中心人工修正 |
| 84–114s | 第四乐章 · 组织与资料 | 党务台账（发展历程抽屉）→ 成员管理（账号关联）→ 材料与档案 → 知识库检索 → 通知中心 → 组织架构 |
| 114–132s | 第五乐章 · 权限治理 | 角色与权限（授权操作 → 发布权限）→ 领域包按需启用 |
| 132–164s | 第六乐章 · Concerto Agent | 欢迎页模板 → 一句话生成任务计划（变更预览 → 确认执行）→ 执行回执 → 6 位专家 |
| 164–180s | 尾声 | 移动端双机 → 技术底座 → 结尾 Slogan → GitHub 卡 |

## 重新生成

```powershell
npm install playwright-core ffmpeg-static @fontsource/noto-sans-sc
$env:HTML='flash4.html'; $env:OUT='frames-flash4'
node src-flash4/check4.mjs                 # 自检：时长 / 镜头数 / 定格数 / 全程扫描报错
node src-flash4/dump-cuts4.mjs             # 导出切点 cuts-flash4.json 与事件 holds-flash4.json
node src-flash4/render-flash.mjs full      # 输出 frames-flash4/f_%05d.jpg（5400 帧）
node src-flash4/synth-flash4.mjs           # 输出 bgm-flash4.wav
& (node -e "process.stdout.write(require('ffmpeg-static'))") -y -framerate 30 -i frames-flash4\f_%05d.jpg -i bgm-flash4.wav `
  -c:v libx264 -preset slow -crf 17 -pix_fmt yuv420p -r 30 -c:a aac -b:a 192k -shortest -movflags +faststart out.mp4
```

单帧校对：`node src-flash4/check4.mjs 19 43.5 70.8 113.5 146`（输出 `preview-flash4/t_*.jpg`）。

## 2K 60fps 版本

```powershell
$env:HTML='flash4.html'; $env:OUT='frames-flash4-2k'; $env:SCALE='1.3333333333333333'; $env:FPS='60'
node src-flash4/render-flash.mjs full      # 输出 frames-flash4-2k/f_%05d.jpg（10800 帧）
& (node -e "process.stdout.write(require('ffmpeg-static'))") -y -framerate 60 -i frames-flash4-2k\f_%05d.jpg -i bgm-flash4.wav `
  -c:v libx264 -preset medium -crf 20 -pix_fmt yuv420p -r 60 -c:a aac -b:a 192k -shortest -movflags +faststart out-2k60.mp4
```

> 2K60 用 CRF 20（1080p30 用 CRF 17）：180 秒的 2K60 在 CRF 17 下会超过 GitHub 单文件 100 MB 上限，CRF 20 可控制在 80 MB 左右，界面类画面肉眼无差别。

