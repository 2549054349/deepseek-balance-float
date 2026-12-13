# DeepSeek 余额悬浮 · DeepSeek Balance Float

一条能拖来拖去的悬浮小条，只干一件事：把 DeepSeek API 账户余额显示在你眼前。

只连官方接口 `https://api.deepseek.com/user/balance`，**不内置任何中转站、不接受自定义 baseUrl**，key 只存在本机。

## 功能

- 悬浮条常驻，显示一个很小的余额数字，可上下左右拖动，位置记住
- 点悬浮条立即刷新
- 「粘贴」按钮：读剪贴板最近一条内容，自动从中提取 `sk-` 开头的 key 并保存、查询
- 刷新失败不清零：保留上一次的数字，只把状态点变橙色，一眼看出是没连上而不是没钱了
- 请求超时收紧到 6 秒 / 10 秒，弱网下不长期占用连接
- 被系统回收后 90 秒内自动把悬浮条拉回来
- **夜间静默**：1:00–6:00 服务自行退出，6:00 用 `AlarmManager.setAndAllowWhileIdle` 拉起
- 刷新间隔可选 30 秒 / 1 分钟 / 5 分钟

## 接口

```
GET https://api.deepseek.com/user/balance
Authorization: Bearer sk-...
```

返回 `is_available` 与 `balance_infos[{currency, total_balance, granted_balance, topped_up_balance}]`。401 / 402 有单独提示。

## 权限

`INTERNET`、`ACCESS_NETWORK_STATE`、`SYSTEM_ALERT_WINDOW`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_DATA_SYNC`、`FOREGROUND_SERVICE_SPECIAL_USE`、`POST_NOTIFICATIONS`。

## 两个实现细节

**前台服务类型用 `specialUse`，不是 `dataSync`。** Android 15 对 `dataSync` 有 6 小时 / 24 小时的总额度，到点系统直接把服务掐掉，悬浮条就没了。`specialUse` 需要 `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` 声明用途。

**内存占用不是问题，被系统清理才是。** 整个应用常驻约 15–30 MB，6 GB 机器上跑大型游戏，内存不是瓶颈；真正的风险是厂商的后台清理、LMK 极端回收、弱网断连、游戏模式屏蔽悬浮窗。所以才有失败保留旧值、90 秒自愈、夜间静默这三套机制。

## 构建

```bash
gradle assembleDebug
```

## 版本记录

| 版本 | 变化 |
|---|---|
| v1.0 | 首个版本：悬浮条 + 定时查询 |
| v1.1 | 加「粘贴」按钮，自动提取剪贴板里的 key |
| v1.2 | 抗后台清理：失败保留旧余额、超时收紧、90 秒自愈 |
| v1.3 | 前台服务类型 `dataSync` → `specialUse`，避开 Android 15 时长限制 |
| v1.4 | 夜间静默 1:00–6:00，6:00 自动拉起 |

## 已知限制

- 只支持 DeepSeek 官方接口，用中转站的账号查不出来（这是设计）
- 需要手动授予「显示在其他应用上层」和「允许后台运行」，否则悬浮条会被系统收回

## License

MIT