# Direct Automake program targets do not generate BUILT_SOURCES themselves.
.PHONY: generated
generated: $(BUILT_SOURCES)
