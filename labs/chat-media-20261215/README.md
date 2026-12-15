# Partner / 伴侣 · 2.7.5 Media Lab

**独立联调版，不是正式更新。** Android 单独安装 APK；iPhone 用 Xcode 选自己的 Team 后运行（不是 IPA）。iPhone 使用测试配置 A、Android 使用 B。配置只在私聊发放，不接受正式账号；测试请只用自制图片和语音。输入栏从左到右是附件、输入框、相机、麦克风；输入文字后可发送。两三张照片可叠放展开。正式版服务器、聊天和旧发行版未改。

**Separate test app, not a production update.** Install the Android APK alongside Partner; open the iOS ZIP in Xcode and run with your own Team (not a signed IPA). Private short-lived fixtures are required, one per device. Use non-sensitive samples only. The composer has attachment, text, camera and microphone controls, and groups two or three photos in a stack.

**獨立聯調版，不是正式更新。** Android 另裝 APK，iPhone 用 Xcode 個人團隊簽署。兩端使用不同的私下測試設定。可測相機、兩至三張疊圖和語音；請勿使用私人素材。

**独立した検証用アプリです。** Android は APK、iPhone は Xcode と個人のチームでインストールしてください。端末ごとに別のテスト設定を使い、カメラ・写真の重ね表示・音声はテスト素材だけで確認してください。

**별도 테스트 앱이며 정식 업데이트가 아닙니다.** Android는 APK를 별도로 설치하고, iPhone은 Xcode에서 본인의 Team으로 실행하세요. 기기마다 다른 비공개 테스트 설정을 사용하고 사진과 음성은 샘플로만 시험하세요.

## Reproduce

Starting at `4f2e4dd84c5edfcd4cecf353c0b78f0ffe624bf1`, apply [android.patch](android.patch) or [ios.patch](ios.patch) from the repository root in a disposable checkout. Android needs a disposable test keystore; keys, synthetic session credentials, provisioning profiles and personal data are not part of this release.

## Verification

- Cloudflare isolated Worker/D1/private R2: encrypted chat pointers for three generated JPEGs, generated AAC in reverse, download/digest/decrypt checks and read receipts in both directions. Earlier checks covered exact retry and wrong-pair denial.
- Android APK: v2/v3 signature verified, installed and cold-launched in a Pixel emulator. SHA-256: `d28f277fafe3a872844e0efe3801e9c9d2b6edcbd0a3829479333f0c0f13b76a`.
- iPhone Xcode ZIP: Release simulator built, installed and launched. SHA-256: `a908ff9035dfc40e4132be2a71afa0ca6ea37b4c4d97e5d3c45b932245801514`.
- Not verified: iPhone-to-Huawei physical camera/microphone, native media transfer or exact visual equivalence. This does not enable media on the production origin.
