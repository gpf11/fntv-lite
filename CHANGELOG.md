# 更新记录

> 2026-12-26：按要求清理并重建了 git 历史，以下为清理后首次公开发布的版本。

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
