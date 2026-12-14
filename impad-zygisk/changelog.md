> **Zygisk 模式**：下载 `impad.ultra-zygisk-1.6.4.zip`，刷入后重启即可，支持在线检查更新与 WebUI 管理作用域。  
> **LSPosed 模式**：下载 `impad.ultra-1.6.4-release.apk`，勾选目标应用后强行停止目标应用重开。  
> **注意**：请勿在 Zygisk 与 LSPosed 中同时对同一应用生效。

### 更新说明

- **优化拼多多适配**：Zygisk 与 LSPosed 双模式升级为零 Hook 路径并覆盖后台进程，免 DexKit 扫描，减少偶尔掉登录的情况。

### 升级建议

- Zygisk 用户覆盖刷入并重启即可，原有配置自动保留；
- LSPosed 用户覆盖安装后强行停止目标应用重开。
