<div align="center">

# FnTV Lite

**飞牛TV 轻量开源版 —— 老电视也能流畅看飞牛影视**

Android 4.3 ~ 13 · 纯 Java · 零第三方依赖 · 安装包约 130 KB

[![Release](https://img.shields.io/github/v/release/gpf11/fntv-lite?style=flat-square)](https://github.com/gpf11/fntv-lite/releases/latest)
[![License](https://img.shields.io/github/license/gpf11/fntv-lite?style=flat-square)](LICENSE)
[![CI](https://github.com/gpf11/fntv-lite/actions/workflows/build.yml/badge.svg)](https://github.com/gpf11/fntv-lite/actions/workflows/build.yml)
[![Platform](https://img.shields.io/badge/Android-4.3%20~%2013-brightgreen?style=flat-square)](#兼容性)

[下载安装](#下载安装) · [功能特性](#功能特性) · [服务器地址怎么填](#服务器地址怎么填) · [常见问题](#常见问题)

</div>

---

FnTV Lite 是飞牛影视（fnOS）的第三方电视客户端，面向 Android 4.3 ~ 13、没有 Google 服务的老电视和电视盒子。
打开应用、填入 fnOS 地址和账号，即可直接使用服务器上已有的**媒体库、扩展库、观看进度和电视直播源**。

> [!NOTE]
> 本项目为第三方开源客户端，与飞牛（fnOS）官方无关。

## 功能特性

### 🏠 首页

打开即见服务器媒体库和「继续观看」，不用层层点菜单；媒体库、扩展库、直播源全部自动带入。

![首页](screenshots/01-home.png)

### 🎬 详情页

背景大图 + 竖版海报、评分 / 年份 / 时长 / 清晰度标签、干净简介、多季切换、选集区间、观看进度。

![详情页](screenshots/02-detail.png)

### ▶️ 播放器

断点续播、多音轨、上一集 / 下一集、方向键快进快退（左/右 10 秒、上/下 60 秒）。

![播放器](screenshots/03-player.png)

### 💬 字幕

在线搜索字幕、片源字幕流，可调字号与偏移。

![字幕](screenshots/04-subtitle.png)

### 🧩 在线扩展库

自动识别 fnmedia-ext 的在线扩展库（热门电影 / 剧集 / 动漫 / 综艺等），搜索自动并入在线条目。

![在线扩展库](screenshots/06-library.png)

### 📡 电视直播

自动带入你在自己飞牛服务器上配好的直播源（LiveChannel）和 M3U 直播源；「来源 + 自带分组」两级切换；每行 5 张方形频道卡；焦点悬停**静音预览**；频道列表、线路切换、底栏台标。

![电视直播](screenshots/05-live.png)

![直播播放](screenshots/08-live-player.png)

### 🔍 搜索

拼音首字母模糊搜索（内置 6768 字拼音表），本地 + 服务器 + 在线结果合并；输入纯字母/数字关键词时，会向百度联想接口（HTTPS）要中文候选词。

![搜索](screenshots/07-search.png)

### 🔐 登录

账号密码 / 扫码登录、多账号管理。

| 账号密码 | 扫码登录 |
|:---:|:---:|
| ![登录](screenshots/09-login.png) | ![扫码登录](screenshots/10-scan.png) |

### ⚡ 性能

首页分段渲染、图片内存缓存、直播分页懒加载；最低 Android 4.3、零第三方依赖，APK 约 130 KB。

## 下载安装

1. 下载 [`fntv-lite-1.0.5.apk`](https://github.com/gpf11/fntv-lite/releases/download/v1.0.5/fntv-lite-1.0.5.apk)（[Releases](https://github.com/gpf11/fntv-lite/releases/latest) 页 / 仓库 [`apk/`](apk/fntv-lite-1.0.5.apk) 目录均有）
2. 通过 U 盘 / 电视文件管理安装，或执行 `adb install fntv-lite-1.0.5.apk`
3. 在电视桌面打开「飞牛TV Lite」

> [!IMPORTANT]
> 仅支持 Android 4.3 ~ Android 13。Android 14 及以上会因 targetSdk 18 拒绝安装，请使用官方客户端。

## 服务器地址怎么填

首次打开填入 fnOS 的地址即可，**只填 IP 也行**（自动补全 `http://` 和默认端口 `:8005`）。

| 填什么 | 实际访问 | 能看到的库 |
|---|---|---|
| `192.168.1.100` 或 `192.168.1.100:8005` | 飞牛影视服务（trim.media）本体 | 本地库 + 直播库（实测 10 + 2） |
| `192.168.1.100:5666` | fnOS 系统门户 + fnmedia-ext 在线扩展 | 本地库 + 在线扩展库 + 直播库（实测 10 + 8 + 2） |

**为什么同一个影视库会有两个端口？**

- **8005** 是飞牛影视服务自己的端口，官方 App 直连的就是它；
- **5666** 是 fnOS 系统门户的端口（HTTPS 为 5667）。装了「飞牛影视在线扩展（fnmedia-ext）」后，它在 5666 上接管官方影视入口，把 `/v/api/...` 请求转发给 8005 的同一个影视服务，并额外注入在线扩展库和在线搜索结果。

因此两边看到的是**同一份本地媒体库**，只是 5666 多了一层扩展。

> [!TIP]
> 服务器装过 fnmedia-ext → 推荐填 `:5666`；没装 → 填 8005 或只填 IP 即可。

## 快速开始

1. 填服务器地址（见上一节）
2. 输入 fnOS 账号密码，或点「扫码登录」用手机飞牛 App 扫码
3. 登录后自动带入：你的媒体库（含扩展库）、继续观看、**服务器里已配好的电视直播源**

无需其他配置，和官方 App 一样开箱即用。

## 电视直播使用说明

- **服务器直播源**：在飞牛影视「媒体库 → 新增 → 电视直播」里配好你自己的直播源（源由你自行在服务器端配置，应用不自带任何频道）；本应用自动带入频道、分组、台标
- **M3U 直播源**：直播页按「菜单」键可填 M3U 地址或本地路径（`/sdcard/fntv-live.m3u`）；留空时若 `/sdcard/fntv-live.m3u` 存在则优先用它，否则用服务器直播源
- 直播页：左右移动焦点即切换「来源 / 自带分组」标签，上下在标签行与频道网格间移动；焦点停在频道卡片上会**静音预览**该频道，按「确定」进入全屏播放
- 播放页：上下键换台，「确定」呼出频道列表，「菜单」切换线路，「返回」收起

## 兼容性

- Android 4.3 (API 18) ~ Android 13 (API 33)
- 实测：小米电视 2 49 寸（Android 4.3，1920×1080）
- 无 GMS / WebView 依赖
- 横屏 16:9，按 1080p 设计并实测；低分辨率屏未逐台验证，详见 [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md)
- 「Android 14 及以上拒装」的例外：可用 `adb install --bypass-low-target-sdk-block` 侧载，但官方不做保证

## 从源码构建

需要 JDK 17、`zip` 与 Android SDK（`platforms/android-34`、`build-tools/34.0.0`、R8 —— `cmdline-tools` 或回退 `build-tools/*/lib/d8.jar`）：

```bash
JAVA_HOME=/path/to/jdk17 ANDROID_HOME=/path/to/android-sdk ./build.sh
# 产物：build/fntv-lite.apk
```

- 不用 Gradle：`aapt2 + javac + R8 + apksigner` 一条龙
- 首次构建会自动生成签名密钥 `keystore/release.jks`（已在 `.gitignore`）
- 源码：`src/com/fntv/lite/*.java`、`res/`、`AndroidManifest.xml`、`proguard.cfg`
- CI 里没有私钥，每次生成临时签名，产物不能覆盖安装 Release 签名版；升级请以 Release 页的 APK 为准

## 技术说明

- 对接飞牛影视 HTTP API（`authx` 签名、`x-trim-client` 请求头），协议逆向自官方飞牛TV 1.4.2
- `API_KEY` / `SIGN_KEY` 是官方客户端里的协议固定密钥，公开源码后无法保密，仅用于与自己的服务器通信，不能当作服务端信任依据
- 无第三方库：JSON 用 `org.json`；图片解码 / 内存缓存 / 圆角、二维码编码、SRT / VTT / ASS 字幕解析均为自实现
- 播放用系统 `MediaPlayer` + `SurfaceView`；直播走 `LocalProxy` 补 Referer / UA

## 常见问题

### 登录提示连接失败？

确认服务器地址和端口（默认 `8005`，装了影视扩展用 `5666`）、电视与 NAS 在同一网段、飞牛影视服务已启动。

### 首页没有扩展库？

扩展库由服务端的 fnmedia-ext 提供，需要从 `5666` 端口访问。

### 直播没有频道？

先在飞牛影视「媒体库 → 新增 → 电视直播」里配好源；没有服务器直播源时，直播页按「菜单」键可填 M3U 地址。

### 怎么搜索字幕、调字幕？

播放中按「菜单」→ 搜索字幕（中文 / 英文），可选字号、偏移、片源字幕流。

### 老盒子没有输入法，怎么填服务器地址？

本应用的输入依赖系统输入法（扫码登录除外），请先安装任一输入法，或接 USB 键盘/遥控器输入。

### Android 14 以上为什么装不上？

targetSdk 18（为了兼容 Android 4.3），Android 14+ 会拒绝安装，请用官方客户端。

## 免责声明

- 非官方项目，与飞牛（fnOS）官方无关
- 仅供学习交流，请支持官方客户端
- 「飞牛」等相关商标归其所有者

## License

[MIT](LICENSE)
