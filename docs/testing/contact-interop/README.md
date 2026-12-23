# iPhone 与 Android 离线聊天互测

从仓库根目录运行。需要 macOS 的 `afconvert`、`afinfo`，支持 CryptoKit 的 Swift，JDK 17，Node.js 24，以及 Android 测试所用的 JSON-java 20240303。脚本会核对本地 JAR 的 SHA-256。

```sh
export ORG_JSON_JAR=/absolute/path/to/json-20240303.jar
bash docs/testing/contact-interop/run.sh
```

## 如何验证双向同步

- Swift 和 Java 使用各自的 `ContactChat` 以及 Swift 的 `ChatMediaCodec`、`ChatMediaTransport` 和 Java 的 `ContactMedia`。每次运行都会生成一对已绑定的测试身份、会话、密钥和样本文件。
- 客户端通过本地管道与 Node 测试进程交换数据。测试进程直接调用仓库中的[聊天处理程序](../../../server/contact/contact-worker.deployed.js)与[附件处理程序](../../../server/contact-media-staging/media-worker.mjs)，用内存 SQLite 和内存对象存储保存本轮状态。测试结束后清理临时目录。
- 双方各发送一条带表情和换行的文字、一张合成 JPEG 和一段 1 秒的单声道 16 kHz AAC/M4A 录音样本。接收端逐字节核对解密的文件，同时验证消息顺序、增量拉取和已读回执。
- 聊天和附件写入成功后，测试进程分别丢弃 2 次文字发送回执和 4 次上传回执。客户端复用原消息 ID 和密文重试，回读已存附件以免重复上传。最终应有 6 条消息、6 条已读记录和 4 个附件。

若 macOS 环境缺少可用的 AAC 编码器，可设置 `ALLOW_PCM_FIXTURE=1` 再运行。使用 PCM/M4A 时，输出会注明编码格式。此模式仅覆盖音频文件传输和字节一致性。

本测试全程离线，不需要真实账号或设备。运营商连通性、云端持久化、手机录音播放和界面仍需单独验证。
