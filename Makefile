VASM ?= vasmm68k_mot
PYTHON ?= python3
SERIES = 2.5
BLOCKS ?= large
SHARE ?= /Volumes/documents/ql/snl

.PHONY: all build deploy release test
all: build

# A requested build always gets its own FIX number, even with unchanged source.
build:
	$(PYTHON) tools/build_driver.py "$(VASM)" "$(SERIES)" "$(SHARE)" "$(BLOCKS)"

deploy:
	$(PYTHON) tools/build_driver.py --deploy "$(SHARE)"

# Copy the tested binary into bin/ without rebuilding or bumping VERSION.
release:
	$(PYTHON) tools/build_driver.py --release

test:
	$(PYTHON) -B -m unittest discover -s tests -t . -q
