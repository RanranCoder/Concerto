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
