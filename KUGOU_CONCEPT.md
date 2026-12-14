# 酷狗概念版云端源（feature/kugou）

酷狗概念版（`com.kugou.android.lite`）在本项目中与网易云音乐、QQ音乐**完全对等**：同一套登录生命周期、同一套设置入口、同一套云端页/搜索/详情/歌词/播放链路，并在其内部挂一个每天静默执行的「概念版 VIP 领取」任务。

## 1. 代码位置

| 路径 | 职责 |
| --- | --- |
| `feature/kugou/KugouCrypto.kt` | MD5、AES-CBC/PKCS7（密钥按 UTF-8 文本使用）、raw RSA、zlib、Base64 |
| `feature/kugou/KugouSignature.kt` | Android 签名（lite 盐）、web 签名、tracker key、GUID→MID、params key |
| `feature/kugou/KugouDevice.kt` | 设备身份只生成一次并持久化（GUID / MID / dfid / dev / mac） |
| `feature/kugou/KugouSession.kt` | 多账号模型与版本化 JSON codec |
| `feature/kugou/KugouApi.kt` | 二维码登录、token 刷新、账号/VIP、歌单/专辑/歌手/搜索/推荐/榜单、tracker 取链、官方 KRC、签到与 VIP 领取 |
| `feature/kugou/KugouModels.kt` | 酷狗 JSON → `Song` / `CloudPlaylist`，音质档位映射 |
| `feature/kugou/KugouKrc.kt` | KRC 解密（`krc1` + 16 字节 XOR + zlib）与 `[language:]` 翻译头 |
| `feature/kugou/KugouDailyBounty.kt` | 每日领取的幂等状态机与执行器（纯 JVM） |
| `feature/kugou/KugouDailyStore.kt` | 领取结果的 SharedPreferences 存储 |
| `ui/KugouLoginActivity.kt` | App 内二维码登录页（zxing 渲染 + 轮询） |
| `ui/KugouSettingsPage.kt` | 账号、今日领取状态、手动重试、音质 |
| `ui/KugouHomePage.kt` | 「首页内容 = 酷狗概念版」时的首页 |
| `ui/CloudHubPage.kt` | 云端页新增 `kugouSection`，与网易云/QQ 并列 |
| `app/src/test/.../KugouProtocolTest.kt` | 23 个单元测试（签名、MID、KRC、多账号、幂等、风控） |

## 2. 登录与会话

1. `GET https://login-user.kugou.com/v2/qrcode`（web 签名）取二维码 key；
2. App 渲染 `https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=<key>`；
3. 每 1.5 s 轮询 `GET /v2/get_userinfo_qrcode`：`0` 过期、`1` 等待、`2` 已扫码、`4` 已授权并返回 `token`/`userid`；
4. 结果通过 Activity result 回到 `AuraViewModel.completeKugouLogin`，先落盘 Token 再取用户资料（所有请求都从 `AuraApplication` 读 Token）；
5. Token 与网易云/QQ 一样经由 `SecureSession`（Android Keystore，AES-GCM）加密，按账号写入 `kugouSession` 槽位；退出登录、删除账号即清除。

**设备身份**：`GUID`（UUIDv4）→ `MID = BigInteger(md5(guid), 16).toString()`，与 `dfid/dev/mac` 一起在 `aura.kugou.device` 中**只生成一次**并永久复用。这是签到类接口最关键的风控要求：每天重新生成设备会让账号被判定为新设备。

**Token 刷新**：每 24 小时检查一次，`POST /v5/login_by_token`。请求体包含 `p3`（AES-CBC）、`t1/t2`（AES-CBC）、`pk`（**raw RSA**：明文右补零到模长后无填充指数运算）、`params`（一次性 AES 会话密文）；响应中的 `secu_params` 用同一会话密钥解密后取新 `token`/`vip_token`。刷新失败保留旧 Token，只有用户显式退出才删除。

## 3. 取链与播放

- 匿名直链已失效，取链必须登录：`POST https://gateway.kugou.com/v6/priv_url`，`x-router: tracker.kugou.com`；
- 请求体带 `qualities`（128/320/flac/high/viper_*），服务端按账号 VIP 权限返回可用档位；`tracker_param.key = md5(hash + 盐 + appid + mid + userid)`；
- 返回后按档位从高到低挑选，写入 `PlaybackStreams.kugouRecords`，Media3 通过 `aura://kugou/<hash>?album_audio_id=…` 解析；
- 防盗链：第一级 DataSource 对该 host 设置 `Referer: https://www.kugou.com/`，无需本地代理；
- 音量/缓存策略与其它源共用：`PlaybackAudioCache` 的 key 增加 `kugou` 前缀，蜂窝网络按「流量与缓存」中的上限降级；
- 下载 `MusicDownloads` 按 provider 选择 Referer，酷狗下载记录使用 `kugou:` 前缀避免与网易云 id 冲突。

## 4. 歌词

`lyrics.kugou.com/search?hash=…` 选中候选后 `download?fmt=krc`，返回 base64；`KugouKrc` 跳过 4 字节 `krc1`、与固定 16 字节 key 做 XOR、zlib 解压，得到逐字 `<offset,duration,0>` 文本与 `[language:]` 翻译头，直接交给现有 `LyricParse`（无需新解析器）。KRC 不可用时回退同候选的 LRC，再回退到公开歌词目录。

## 5. 每日领取概念版 VIP

| 功能 | 接口 | 参数 |
| --- | --- | --- |
| 每日签到 | `POST /youth/v1/recharge/receive_vip_listen_song` | `source_id=90139`、`receive_day=YYYY-MM-DD` |
| VIP 领取 | `POST /youth/v1/listen_song/upgrade_vip_reward` | `kugouid=<userid>`、`ad_type=1` |

- **日期**：`Asia/Shanghai` 日历日，跨时区不会错日；
- **触发**：`AuraViewModel.restoreAccount()`（冷启动）+ `MainActivity.onStart()`（回到前台）；
- **幂等**：按「账号 + 日期」落盘；当天已有尝试记录则自动路径**不发请求**，已 `DONE/ALREADY` 时手动重试也不发请求；
- **顺序与容错**：签到失败仍尝试 VIP 领取；任一接口出现 `ssa-code`、验证码、风控或「频繁」等响应，立即停止并写入 `BLOCKED`，自动路径不再重试，账号页显示「需要手动验证」；
- **只领当天**：不实现未来日期、批量或永久会员；
- **联动播放**：领取成功后重新拉取账号资料，`vip_type/vip_token` 立即进入取链逻辑。

账号页入口：设置 → 云端 → 通用 → 酷狗概念版；「今日领取状态」一行同时提供手动重试。

## 6. 验证

- `app/src/test/java/btm/m/auraplayer/feature/kugou/KugouProtocolTest.kt`，23 个用例，覆盖签名向量、MID 十进制、tracker key、KRC 解密与拒绝非法载荷、多账号 codec、北京时间日界、自动/手动幂等、风控停止、签到失败仍领 VIP、会话过期、跨日重跑；
- 签名/MID/tracker/KRC 的期望值由独立 Perl 实现（`Digest::MD5`、`Math::BigInt`、`Compress::Zlib`）生成，不是用被测代码自证；
- 纯逻辑层已在 JDK 21 + Kotlin 2.1.20 下编译并运行：`OK (23 tests)`。

未在此环境验证：APK 构建（缺少 Android SDK）、真机登录/取链（需要真实账号与酷狗客户端扫码）。接口字段与签名以当前抓包与公开实现为准，服务端变更时需重新核对。

## 7. 声明

仅供个人使用与学习研究，不保证会员权益的持续性或可用性。酷狗接口、签名与风控策略可能随时变化，使用者需自行评估并遵守酷狗平台条款；由此产生的一切后果由使用者承担。
