# Makefile: wrapper sobre CMake para la extensión Loern

BUILD_ROOT   ?= build
GENERATOR    ?= Ninja
JOBS         ?= $(shell nproc)
LBUG_VERSION := 0.23.1
LBUG_SRC     ?=               # opcional: checkout local de ladybug
CXX 	     ?= g++

CMAKE_COMMON = -G $(GENERATOR) -DLBUG_VERSION=$(LBUG_VERSION)
ifneq ($(LBUG_SRC),)
	CMAKE_COMMON += -DLBUG_SOURCE_DIR=$(LBUG_SRC)
endif

# $(1)=nombre del build dir, $(2)=flags extra de CMake
define configure_and_build
	CXX=$(CXX) cmake -S . -B $(BUILD_ROOT)/$(1) $(CMAKE_COMMON) $(2)
	cmake --build $(BUILD_ROOT)/$(1) -j$(JOBS)
endef

.PHONY: all release debug relwithdebinfo asan tsan \
install-ext uninstall-ext clean distclean

all: release

release:
	$(call configure_and_build,release,-DCMAKE_BUILD_TYPE=Release \
	-DCMAKE_INTERPROCEDURAL_OPTIMIZATION=ON)

debug:
	$(call configure_and_build,debug,-DCMAKE_BUILD_TYPE=Debug)

relwithdebinfo:
	$(call configure_and_build,relwithdebinfo,-DCMAKE_BUILD_TYPE=RelWithDebInfo)

asan:
	$(call configure_and_build,asan,-DCMAKE_BUILD_TYPE=Debug \
	-DSANITIZE=address,undefined)

tsan:
	$(call configure_and_build,tsan,-DCMAKE_BUILD_TYPE=Debug -DSANITIZE=thread)

# Copia la extensión compilada a donde la cargue lbug
EXT_DIR ?= $(HOME)/.lbug/extension
CONFIG  ?= release
install-ext: $(CONFIG)
	mkdir -p $(EXT_DIR)
	cp $(BUILD_ROOT)/$(CONFIG)/lib/loern.lbug_extension $(EXT_DIR)/

uninstall-ext:
	rm -f $(EXT_DIR)/loern.lbug_extension

clean:
	@for d in $(BUILD_ROOT)/*/; do \
	cmake --build $$d --target clean 2>/dev/null || true; \
	done

distclean:
	rm -rf $(BUILD_ROOT)