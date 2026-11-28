.PHONY: gate ui-test ui-full ui-narrow force-stop-relaunch upgrade-install
UI_TEST_MODE ?= focused
# MSGR-17.3-ANDROID: the class whose card-left pin only discriminates below 330dp (CI's default emulator is 320dp).
NARROW_UI_CLASS ?= app.msgr.android.ChatListFolderMenuTest

# `./gradlew check` also runs test/test_ui_*.py (root uiScheduleCheck, MSGR-17.3-ANDROID).
gate:
	./gradlew build check --console=plain
	bash scripts/gate/detekt-fixture.sh
	$(MAKE) ui-test UI_TEST_MODE=$(UI_TEST_MODE)

ui-test:
	python3 scripts/ci/ui-tests.py --mode $(UI_TEST_MODE) --receipt build/ui-selection.json -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain

ui-full:
	$(MAKE) ui-test UI_TEST_MODE=full

# Optional local reproduction, not a gate phase: the whole folder-menu class on the 320dp managed device (Nexus One).
# The gate's own narrow proof is ChatListFolderMenuNarrowTest, which lays the screen out 320dp wide on any device.
ui-narrow:
	./gradlew narrowPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=$(NARROW_UI_CLASS) --console=plain

# MSGR-3.17-ANDROID AC5: onboarding completed, then a real `am force-stop`, then a relaunch in a new process — driven
# from the host because instrumentation cannot kill its own process. The gate runs it inside its `instrumented` phase:
# :app:forceStopRelaunch (MSGR-3.17 AC5 + MSGR-3.20 AC1 + MSGR-20.4 AC1) finalizes mediumPhoneApi35DebugAndroidTest
# (app/build.gradle.kts). This target runs it alone.
# FORCE_STOP_TARGET is `--avd <name>` (booted headless, read-only, then shut down) or `--serial <id>` for an
# already-running device. Receipt: build/force-stop-relaunch.json.
FORCE_STOP_TARGET ?= --avd Medium_Phone_API_35
force-stop-relaunch:
	./gradlew :app:forceStopRelaunch "-PmsgrForceStopTarget=$(FORCE_STOP_TARGET)" --console=plain

# MSGR-25.2-ANDROID AC4: a real `adb install -r` of this build over one built from the merge-base with origin/main.
# Receipt: build/upgrade-install.json.
upgrade-install:
	./gradlew :app:upgradeInstall "-PmsgrForceStopTarget=$(FORCE_STOP_TARGET)" --console=plain
