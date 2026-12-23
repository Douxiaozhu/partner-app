# 双端手帐离线回归

在仓库根目录运行。需要 macOS、带 CryptoKit 的 Swift 编译器、JDK 17、Node.js 24，以及与 `android/checks` 一致的本地 JSON-java 20240303。脚本校验 JAR 的 SHA-256，不下载依赖。

```bash
export PATH="$JAVA_HOME/bin:$PATH"
export ORG_JSON_JAR="/path/to/json-20240303.jar"
bash docs/testing/interop/run.sh
```

脚本编译仓库里的 Swift 和 Java 业务代码，使用临时目录保存两端队列和模拟 Android 密钥存储的文件。Node.js 在内存中执行归档服务 2.4.2 的六份迁移，用 SQLite 适配 D1 请求，直接调用 Worker。各进程通过管道交换数据，全程只用合成账号和临时凭据。退出后清理临时目录。

- Node.js 执行 v5 注册、取盐和登录，双方分别创建邀请。Android 尝试加入 Apple 邀请时只查询 `/v3/me`，在本地得到 `own_invite_pending`，不上传邀请码、不写入绑定或授权。模拟用户撤销 Android 自己的邀请后，以原 Apple 邀请继续。
- Java 用 `SyncConnection.Service.ready` 逐一校验账号、绑定和手帐服务的匿名健康响应。
- Java 的 `JournalBinding.join` 先解析未绑定的 `/v3/me`。服务接受邀请后关闭回包管道，此时本地保留待确认记录，尚未授权同步。重启 JVM 后不再传入邀请，`observe` 依据已绑定的 `/v3/me` 恢复密钥。核对双方角色、空间和绑定状态，再验证 v4 双方同意和完成导入。后续 Java 进程只使用恢复的密钥。
- Swift 新增地点、想去、约会及普通费用。提交后丢失首个回执，重开队列原样重发。Java 分页解密后标记去过并新增日记，经历断网及丢失回执，从收件记录补确认。
- Swift 核对关联 ID、时间和正文，撤销去过并编辑日记。服务拒绝过期修改，Java 再次核对结果。两端都检查礼物及其专属照片未进入投影。最终应有 5 条共享记录、8 次写入。

测试覆盖绑定恢复、业务对象、投影、加解密、收发队列和归档服务协议。真机网络可达性、已部署服务、系统密钥存储和后台调度、界面及实际图片传输需要另测。
