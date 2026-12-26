# 伴侣 · iPhone 2.7.25（64）

在原 Mac 上用 Xcode 打开工程，沿用原 Team 和 `app.betweenus.offlinediary`。升级前导出备份，出现签名冲突时保留现有应用。

**内部开发测试，未发布。** 配套 iPhone 64 和 Android 体验版 68。

## 共享与本机对话历史

**简体中文**　底栏「共享」集中两人聊天、AI 聊天和经期共享。内测 Gemini 页右滑打开全屏历史，左滑回到聊天。点右上角放大镜搜索本机问题和回复，点结果跳到对应消息。

**繁體中文**　底部「共享」集中兩人聊天、AI 聊天和經期共享。內測 Gemini 頁面向右滑可開啟全螢幕歷程，向左滑返回。點右上角放大鏡，在本機搜尋問題和回覆，點選結果可跳至對應訊息。

**English**　The Shared tab brings together partner chat, AI chat and cycle sharing. In the private Gemini build, swipe right for full-screen history and left to return. Tap the top-right search icon to find questions and replies on this device. Select a result to jump to the matching exchange.

**日本語**　「共有」タブから二人のチャット、AI チャット、周期の共有を開けます。非公開版の Gemini で右にスワイプすると履歴を全画面で表示し、左にスワイプすると戻ります。右上の虫眼鏡で端末内の質問と回答を検索し、結果をタップすると該当のやり取りに移動できます。

**한국어**　공유 탭에서 둘만의 채팅, AI 채팅과 생리 주기 공유를 열 수 있어요. 비공개 Gemini 화면에서 오른쪽으로 밀면 전체 화면 기록이 열리고 왼쪽으로 밀면 돌아가요. 오른쪽 위 돋보기로 기기에 저장된 질문과 답변을 검색하고 결과를 눌러 해당 메시지로 이동하세요.

## iPhone 启动

打开本机手帐时显示进度，数据库准备、记录解码和校验、媒体统计及钥匙串读取移到后台，应用锁核验通过前不显示私人内容。未更换数据库或账号。若启动持续卡住，请保留原 App，记录停留页面和大致时间，不要卸载。


## 验收

1. 打开「共享」，分别进入「两人聊天」「AI 聊天」和「经期共享」。首页仍保留「AI 灵感」。进入共享页不会自动分享任何记录。
2. 在私有 Gemini 测试包右滑，或点左上角菜单。点右上角放大镜，输入仅在回复中出现的测试关键词，点结果回到对应轮次。空结果时清除搜索或取消，左滑返回对话。
3. 历史最多保留 20 段，每段最多 24 轮，图片不落入聊天历史。搜索词不送往服务器。真实模型仍仅供符合[条款](https://ai.google.dev/gemini-api/terms)及[地区要求](https://ai.google.dev/gemini-api/docs/available-regions)的成年开发人员使用。请勿输入隐私内容。
4. 应用更新后复核原登录、绑定、手帐、备份和本机对话。经期共享仍由本人开启，详见[经期追踪](../docs/testing/cycle-tracking.md)。公开源码默认关闭真实模型。
