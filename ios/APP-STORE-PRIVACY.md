# App Store privacy and encryption review

- The app-container photo cache reads file size/identity/modification time for cache invalidation. The privacy manifest declares Apple's C617.1 reason. The code does not send those file attributes off-device. The backup importer reads bytes from the selected file rather than accessing its modification or creation timestamp.
- The location sampler uses Swift's monotonic ContinuousClock and does not call the required-reason system uptime API.
- The project uses encrypted pairing, diary synchronization and chat. It does **not** presume an export-compliance exemption. Complete the relevant App Store Connect questionnaire before distribution. Set `INFOPLIST_KEY_ITSAppUsesNonExemptEncryption` to the documented answer at build time only after verification; never set it to NO just to suppress a question. This does not affect local simulator or Development signing.
- Five localized permission files explain their actual use. Neither this manifest nor a local build is evidence of App Review or an export determination.
