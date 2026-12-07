# ZAKO 阶段二：刷写框架

- `ZakoPartitionDetector`：自动探测 `init_boot`（Android 13+）/ `boot`，返回候选给 UI 二次确认，不让人手填分区名。
- `ZakoAvbGuard`：读 `ro.boot.flash.locked` / `verifiedbootstate` / vbmeta，未解锁或校验开启直接拒绝。
- `ZakoBackupManager`：刷前 `dd` 备份原镜像到 `/data/adb/zako-backup/`，带 sha256 清单与 `*.latest` 指针，失败一键还原。
- `ZakoNativeTool`：从 `assets/zako-bin/` 释放 magiskboot / ksud 到私有目录并 `chmod 755`。
- `ZakoFlashEngine`：串联以上步骤，每步可挂回滚点。

二进制不在源码仓库里：CI 构建时从 Magisk / KernelSU 官方 Release 取回放进 `assets/zako-bin/`，
许可与署名见根目录 `NOTICE`。执行器由阶段 3 接 AxManager 的 `createShell()`。
