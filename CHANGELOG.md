# 更新记录

> 2026-12-26：按要求清理并重建了 git 历史，以下为清理后首次公开发布的版本。

## v1.0.3（2026-12-26）

- **修复「退出再进首页海报全没了」**：首页重建视图的瞬间旧视图未回收，堆临时不足会导致整屏图片被跳过且不再重试。现在低内存判定前先 `System.gc()` 再判；仍不足时该图 1.5s 后自动重试（最多 3 次）

## v1.0.2（2026-12-26）

海报来源与稳定性修复（`飞牛刮削`，不依赖 Emby 或本地现成图片）：

- **详情页海报/背景**：分集（Episode）进入详情时沿 guid 逐级向上（Episode → Season → Series）取 **Series.posters** 做竖版海报（回退 Season.posters）、**Series.backdrops** 做背景；不再把 16:9 分集剧照塞进竖海报和背景。修正季列表 guid 解析（多季列表恢复）。无海报时显示片名首字占位
- **搜索**：服务器结果跳过 Episode（剧照不进竖卡）、无 poster 结果不再被丢弃、移除按标题猜海报的队列（会串到别的剧/演员）；本地搜索索引缓存版本升级重新生成
- **收藏列表**：分集收藏不再直接用剧照当竖卡封面
- **首页缓存**：V6 → V7，旧的错图缓存自动作废
- **图片线程**：解码统一串行，避免图片线程卡死导致全 app 海报/台标都不显示
- 文档与截图：直播源说明改为「用户自己服务器上配置的源」（应用不自带任何直播源）；播放器截图更新为按钮完整显示的新版

## v1.0.1（2026-12-26）— 四项独立审计后的修复版

安全问题（审计 P1）：

- **密码不再落盘**：只保存 token；旧版本遗留的明文密码在打开登录页时自动清除
- **凭据仅同源发送**：`Authorization` / `authx` 只附带与服务器同协议+主机+端口的请求；外部字幕、M3U 台标等外链不再带 token
- **字幕路径白名单**：字幕目录/文件名做白名单清洗 + canonical 校验，拒绝 `..` 与路径分隔符
- **文档/截图脱敏**：兼容性文档改为示例 IP；登录/扫码截图中的内网地址、账号与二维码已打码
- Manifest 权限最小化（删掉未用权限，`WRITE_EXTERNAL_STORAGE` → `READ_EXTERNAL_STORAGE`），Activity 显式 `exported`
- `build.sh` 用 `umask 077` 与 `env:` 口令方式调用 apksigner

代码正确性（审计 P1）：

- PlayerActivity：`resolve()` 增加代际号（`playGen`），过期回调不再覆盖状态/泄漏 LocalProxy；`tick()` 改为可取消的单一 `Runnable`；切集重置 `seekTarget`；关闭字幕时取消进行中的字幕加载
- HomeActivity：修掉「刷新被 onPause 取消后 onResume 永久刷不到」的 `pendingRefresh` 丢失
- LivePlayerActivity：频道/线路异步回调加 `channelGen` 代际；`onPlayError` 重试定时器可取消并防双触发；M3U 多线路逐条保存 UA/Referer
- DetailActivity：音轨探测挪到 `render()`（此时 resumeGuid/firstEpGuid 已算好）
- Api：`MAX_BODY` 512KB → 4MB；`delete()` 支持 https 并加连接超时；`isFav` 缓存线程安全；Catalog 单页异常不再拖垮整库
- PosterStore 改 `ConcurrentHashMap`；LocalProxy accept 循环遇瞬时异常不再退出
- 直播播放页加 `FLAG_KEEP_SCREEN_ON`

文档（审计 P0/P1）：

- 删掉不实的「演员表」「选集面板/长按快进」描述
- 统一兼容性表述为 Android 4.3 ~ 13，补 Android 14 的 `--bypass-low-target-sdk-block` 例外说明
- 修正直播键位说明、M3U 优先级、拼音搜索与百度联想披露、库数表述、构建依赖（zip / R8 回退 / proguard.cfg）
- docs/COMPATIBILITY.md 修正 469 频道与「待验证」标题，并加 1.0.1 记录

验证：小米电视2 上从 1.0.0 覆盖安装 1.0.1 成功，首页、直播页、CCTV-1 直播播放冒烟通过；`shared_prefs` 中已无 `pass` 字段。

## v1.0.0（2026-12-26）

首个公开版本。
