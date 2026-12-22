# BOAR's commands in one place. `make start` opens a numbered menu; every entry is also a target below, for scripts and
# agents. Variables: APK=path SERIAL=adb-serial PKG=application-id AVD=name PRESET=name REPORT=file.jsonl
# REQUEST=file.json OUT=dir PACK=file.sqlite. Nothing here uninstalls, wipes app data or pushes. The actions live in scripts/start.sh.

S := scripts/start.sh
export APK SERIAL PKG AVD PRESET REPORT REQUEST OUT PACK

ACTIONS := usb-setup build-release build-debug build-labs pack-test pack-full pack-push \
           list-devices install mirror logcat pull-eval \
           list-avds start-emulator install-emulator \
           bench-preset eval-summary dashboard desktop-runner \
           compile check-release offline-proof engine-updates

.PHONY: start help test $(ACTIONS)

start:
	@$(S)

help:
	@$(S) help

test:
	@$(S) unit-test

$(ACTIONS):
	@$(S) $@
