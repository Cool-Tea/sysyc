include Makefile.git

DOMAINNAME = oj.compilers.cpl.icu
ANTLR 		 = java -jar $(ANTLRPATH) -listener -visitor -long-messages
JAVAC 		 = javac -g
JAVA 			 = java

PFILE      = $(shell find . -name "SysYParser.g4")
LFILE      = $(shell find . -name "SysYLexer.g4")
JAVAFILE   = $(shell find . -name "*.java")
JARFILE    = $(shell find . -name "*.jar")
ANTLRPATH  = /usr/share/java/antlr-complete.jar
JARPATH 	 = $(shell echo $(JARFILE) | tr ' ' ':'):$(ANTLRPATH)

WORK_DIR 	= $(shell pwd)
TEST_DIR  = $(WORK_DIR)/tests
OUT_DIR   = $(WORK_DIR)/out
part 	   := code-gen
TESTFILES = $(subst $(TEST_DIR)/,,$(shell find $(TEST_DIR)/$(part) -name "*.sy"))
OUTFILES  = $(addprefix $(OUT_DIR)/, $(subst .sy,.out, $(TESTFILES)))
EXECS     = $(addprefix $(OUT_DIR)/, $(subst .sy,.custom, $(TESTFILES)))
STDEXECS  = $(addprefix $(OUT_DIR)/, $(subst .sy,.std, $(TESTFILES)))

compile: clean antlr
	@$(call git_commit,"make")
	@mkdir -p classes
	@$(JAVAC) $(JAVAFILE) -cp $(JARPATH) -d classes

run: compile
	@java -classpath ./classes:$(JARPATH) Main $(FILEPATH)

antlr: $(LFILE) $(PFILE) 
	@$(ANTLR) $(PFILE) $(LFILE)

$(OUT_DIR)/%.out: $(TEST_DIR)/%.sy $(TEST_DIR)/%.out
	@mkdir -p $(dir $@)
	@echo "TESTING $<"
	@java -classpath ./classes:$(JARPATH) Main $< $@ > $@ 2>&1 ; true
	@$(WORK_DIR)/script/compare.sh $@ $(word 2, $^)

test: compile $(OUTFILES)
	@$(call git_commit, "test")

$(OUT_DIR)/%.custom: $(TEST_DIR)/%.sy
	@mkdir -p $(dir $@)
	@java -classpath ./classes:$(JARPATH) Main $< $(subst .sy,.out, $<) ; true
	@llc $(subst .sy,.out, $<) -o $(subst .sy,.s, $<)
	@clang $(subst .sy,.s, $<) -o $@

$(OUT_DIR)/%.std: $(TEST_DIR)/%.sy $(OUT_DIR)/%.custom
	@clang -xc $< -o $@
	@$(WORK_DIR)/script/check.sh $(word 2, $^) $@

test-ir: compile $(STDEXECS)
	@echo Done

clean:
	@rm -f src/*.tokens
	@rm -f src/*.interp
	@rm -f src/SysYLexer.java src/SysYParser.java src/SysYParserBaseListener.java src/SysYParserBaseVisitor.java src/SysYParserListener.java src/SysYParserVisitor.java
	@rm -rf classes
	@rm -rf out
	@rm -rf src/.antlr


submit: clean
	@git gc
	@bash submit.sh

.PHONY: compile antlr test test-ir run clean submit
