.PHONY: gate ui-test ui-full
UI_TEST_MODE ?= focused

gate:
	./gradlew build check --console=plain
	bash scripts/gate/detekt-fixture.sh
	$(MAKE) ui-test UI_TEST_MODE=$(UI_TEST_MODE)

ui-test:
	python3 scripts/ci/ui-tests.py --mode $(UI_TEST_MODE) --receipt build/ui-selection.json -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain

ui-full:
	$(MAKE) ui-test UI_TEST_MODE=full
