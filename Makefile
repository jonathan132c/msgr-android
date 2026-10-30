.PHONY: gate ui-test ui-full ui-narrow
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
