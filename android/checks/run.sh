#!/usr/bin/env bash
# JDK 17; JSON-java is used for the JVM harness only, not packaged in the app.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ORG_JSON_JAR:?Set ORG_JSON_JAR to the org.json JSON-java 20240303 JAR (absolute path)}"
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT
src=app/src/main/java/app/betweenus/diary
sources=("$src/MemoryReports.java" "$src/AppLockRules.java" "$src/BackupNudge.java" "$src/DiaryModel.java" "$src/DiaryColor.java" "$src/HomeSummary.java" "$src/PlaceActions.java"
         "$src/ReminderQueue.java" "$src/ReminderIndex.java" "$src/DiaryBackup.java" "$src/BackupCipher.java" "$src/PhotoSizing.java")
sources+=("$src/PageStack.java" "$src/MusicLink.java")
sources+=("$src/MemoryInsights.java" "$src/ThumbnailQueue.java" "$src/DiaryExchangeRates.java")
sources+=("$src/CycleLog.java" "$src/PartnerOverview.java" "$src/LocalCopy.java" "$src/PartnerAI.java" "$src/AIChat.java")
sources+=("$src/PlanFootprints.java" "$src/AppLockTrips.java" "$src/ReminderAuthority.java" "$src/AccountLocalCleanup.java")
sources+=("$src/SyncPilot.java" "$src/SyncHealthRace.java" "$src/AccountDetails.java" "$src/AccountPassword.java" "$src/Enrollment.java")
sources+=("$src/SyncConnection.java" "$src/JournalBinding.java" "$src/JournalSchedule.java")
sources+=("$src/SharedCipher.java")
sources+=("$src/PrivateBackupTransport.java" "$src/PrivateBackup.java")
sources+=("$src/DiaryJournalProjection.java" "$src/DiaryJournalCipher.java")
sources+=("$src/DiaryJournalOutbox.java")
sources+=("$src/DiaryJournalSender.java")
sources+=("$src/DiaryJournalInbox.java")
sources+=("$src/DiaryJournalDelta.java" "$src/DiaryJournalRelations.java" "$src/DiaryJournalMediaMemo.java")
sources+=("$src/ChatLocation.java" "$src/ContactChat.java" "$src/ContactMedia.java" "$src/ContactMediaTransport.java" "$src/ContactResumePolicy.java" "$src/ConversationLayout.java" "$src/PhotoStackGeometry.java" "$src/ChatLinkPreview.java" "$src/ChatLinkMetadata.java" "$src/ChatReplyTarget.java" "$src/ContactLocationWire.java" "$src/DateFootprintSampler.java" "$src/MeetLocationFix.java")
for test in checks/*Test.java; do [[ "$test" == */StoreFilesystemTest.java ]] || sources+=("$test"); done
if [[ -n "${ECJ_JAR:-}" ]]; then
  java -jar "$ECJ_JAR" -17 -proc:none -nowarn -cp "$ORG_JSON_JAR" -d "$scratch" "${sources[@]}"
else
  javac -encoding UTF-8 --release 17 -cp "$ORG_JSON_JAR" -d "$scratch" "${sources[@]}"
fi
for test in checks/*Test.java; do
  [[ "$test" == */StoreFilesystemTest.java ]] && continue
  name="$(basename "$test" .java)"
  if [[ "$name" == ContactChatTest ]]; then
    java -Xmx96m -cp "$scratch:$ORG_JSON_JAR" "app.betweenus.diary.$name" checks/contact-vector.json "$scratch/contact-java.json"
  else
  java -Xmx96m -cp "$scratch:$ORG_JSON_JAR" "app.betweenus.diary.$name"
  fi
done
python3 checks/check-copy.py
bash checks/store-harness/run.sh
bash checks/window-chrome-harness/run.sh
