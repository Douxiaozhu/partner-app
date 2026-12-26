#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT HUP INT TERM
compiler="${SWIFTC:-swiftc}"
"$compiler" -frontend -parse -module-cache-path "$scratch/cache" BetweenUs/*.swift Checks/DomainSmoke.swift
"$compiler" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors BetweenUs/Domain.swift BetweenUs/EverydayDomain.swift BetweenUs/UpgradeDomain.swift BetweenUs/BackupTransfer.swift Checks/DomainSmoke.swift Checks/BackupTransferChecks.swift Checks/FrameworkDomainChecks.swift -o "$scratch/domain"
"$scratch/domain"
"$compiler" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors BetweenUs/AccountLocalFiles.swift BetweenUs/CycleLog.swift Checks/CycleChecks.swift -o "$scratch/cycle"
"$scratch/cycle"


"$compiler" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors BetweenUs/Domain.swift BetweenUs/EverydayDomain.swift BetweenUs/UpgradeDomain.swift Checks/ProjectCheck.swift -o "$scratch/project"
"$scratch/project"

"$compiler" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors BetweenUs/Domain.swift BetweenUs/EverydayDomain.swift BetweenUs/UpgradeDomain.swift BetweenUs/SyncPilotWire.swift Checks/SyncPilotChecks.swift -o "$scratch/sync"
"$scratch/sync"

"$compiler" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors BetweenUs/Domain.swift BetweenUs/EverydayDomain.swift BetweenUs/UpgradeDomain.swift BetweenUs/BackupTransfer.swift BetweenUs/WholeDiaryProjection.swift BetweenUs/MeetLocationFix.swift BetweenUs/DateFootprintSampler.swift Checks/WholeDiaryProjectionChecks.swift -o "$scratch/whole"
"$scratch/whole"
"$compiler" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors BetweenUs/Domain.swift BetweenUs/EverydayDomain.swift BetweenUs/UpgradeDomain.swift BetweenUs/SyncPilotWire.swift BetweenUs/WholeDiaryOutbox.swift Checks/WholeDiaryOutboxChecks.swift -o "$scratch/outbox"
"$scratch/outbox"
if [ "$(uname -s)" = Linux ] || [ "$(uname -s)" = Darwin ]; then
  "$compiler" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors BetweenUs/Domain.swift BetweenUs/EverydayDomain.swift BetweenUs/UpgradeDomain.swift BetweenUs/BackupTransfer.swift BetweenUs/WholeDiaryProjection.swift BetweenUs/WholeDiaryCheckpoint.swift BetweenUs/SyncPilotWire.swift Checks/WholeDiaryPullFixtureCipher.swift Checks/WholeDiaryCheckpointChecks.swift -o "$scratch/checkpoint"
  "$scratch/checkpoint"
fi
"$compiler" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors BetweenUs/WholeDiaryDelta.swift Checks/WholeDiaryDeltaChecks.swift -o "$scratch/delta"
"$scratch/delta"
if [ "$(uname -s)" = Darwin ]; then
  "$compiler" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors BetweenUs/AccountLocalFiles.swift BetweenUs/ContactChat.swift Checks/ChatReceiptChecks.swift -o "$scratch/chat"
  "$scratch/chat"
fi
if [ "$(uname -s)" = Darwin ]; then
  "$compiler" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors BetweenUs/AccountLocalFiles.swift BetweenUs/ContactChat.swift Checks/ChatPresentationChecks.swift -o "$scratch/chat-presentation"
  "$scratch/chat-presentation"
  "$compiler" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors BetweenUs/Domain.swift BetweenUs/EverydayDomain.swift BetweenUs/UpgradeDomain.swift BetweenUs/SyncPilotWire.swift BetweenUs/AccountLocalFiles.swift BetweenUs/ContactChat.swift BetweenUs/ChatMediaCodec.swift BetweenUs/ChatMediaTransport.swift BetweenUs/ChatMediaPhoto.swift Checks/ChatMediaChecks.swift -o "$scratch/chat-media"
  "$scratch/chat-media" Checks/Fixtures/chat-media-vector.json
  "$compiler" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors BetweenUs/AccountLocalFiles.swift BetweenUs/ContactChat.swift Checks/ChatHistoryChecks.swift -o "$scratch/chat-history"
  "$scratch/chat-history"
  "$compiler" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors BetweenUs/AccountLocalFiles.swift BetweenUs/ContactChat.swift Checks/ChatComposerChecks.swift -o "$scratch/chat-composer"
  "$scratch/chat-composer"
  "$compiler" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors BetweenUs/Domain.swift BetweenUs/EverydayDomain.swift BetweenUs/UpgradeDomain.swift BetweenUs/AccountLocalFiles.swift BetweenUs/ContactChat.swift Checks/AccountLocalCleanupChecks.swift -o "$scratch/account-cleanup"
  "$scratch/account-cleanup"
  mkdir -p "$scratch/LocaleFixture.app/Contents/MacOS" "$scratch/LocaleFixture.app/Contents/Resources"
  cp BetweenUs/Translations.json "$scratch/LocaleFixture.app/Contents/Resources/"
  "$compiler" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors BetweenUs/Domain.swift BetweenUs/EverydayDomain.swift BetweenUs/UpgradeDomain.swift BetweenUs/BackupTransfer.swift BetweenUs/WholeDiaryProjection.swift BetweenUs/SharedCipher.swift BetweenUs/SyncPilotWire.swift BetweenUs/PartnerAI.swift BetweenUs/AIChat.swift Checks/AIChatChecks.swift Checks/PartnerAIChecks.swift Checks/LocalizationRuntimeChecks.swift -o "$scratch/LocaleFixture.app/Contents/MacOS/LocaleFixture"
  "$scratch/LocaleFixture.app/Contents/MacOS/LocaleFixture"
fi

"$compiler" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors BetweenUs/MeetLocationFix.swift BetweenUs/ContactLocationWire.swift BetweenUs/DateFootprintSampler.swift Checks/DateFootprintSamplerCheck.swift -o "$scratch/footprint"
"$scratch/footprint"

"$compiler" -module-cache-path "$scratch/cache" -swift-version 5 -warnings-as-errors BetweenUs/Domain.swift BetweenUs/EverydayDomain.swift BetweenUs/UpgradeDomain.swift BetweenUs/SyncPilotWire.swift BetweenUs/MusicLink.swift Checks/MusicLinkChecks.swift -o "$scratch/music"
"$scratch/music"

if [ "$(uname -s)" = Darwin ]; then sh Checks/check-privacy.sh; fi

python3 Checks/check-localization.py
python3 Checks/check-chat-navigation.py
