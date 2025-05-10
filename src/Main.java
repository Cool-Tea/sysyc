import java.io.IOException;

import org.antlr.v4.runtime.CharStream;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.tree.ParseTree;
import org.bytedeco.llvm.LLVM.LLVMTargetMachineRef;
import org.bytedeco.llvm.LLVM.LLVMTargetRef;
import org.bytedeco.llvm.global.LLVM;

import static org.bytedeco.llvm.global.LLVM.*;

public class Main {
  static {
    LLVMInitializeCore(LLVM.LLVMGetGlobalPassRegistry());
    LLVMInitializeAllTargetInfos();
    LLVMInitializeAllTargets();
    LLVMInitializeAllTargetMCs();
    LLVMInitializeAllAsmPrinters();
  }

  public static void main(String[] args) throws IOException {
    if (args.length < 2) {
      System.out.println("Must have one input file and one output file!");
      System.exit(1);
    }

    CharStream input = CharStreams.fromFileName(args[0]);
    SysYLexer sysYLexer = new SysYLexer(input);
    sysYLexer.removeErrorListeners();
    SysYLexerErrorListener sysYLexerErrorListener = new SysYLexerErrorListener();
    sysYLexer.addErrorListener(sysYLexerErrorListener);

    CommonTokenStream tokens = new CommonTokenStream(sysYLexer);
    SysYParser sysYParser = new SysYParser(tokens);
    sysYParser.removeErrorListeners();
    SysYParserErrorListener sysYParserErrorListener = new SysYParserErrorListener();
    sysYParser.addErrorListener(sysYParserErrorListener);

    ParseTree parseTree = sysYParser.program();

    if (sysYParserErrorListener.hasError()) {
      System.exit(1);
    }

    SysYCodeGenerator generator = new SysYCodeGenerator();
    generator.visit(parseTree);
    // generator.printModule();

    // SysYAssembler assembler = new SysYAssembler(generator.getModule());
    // assembler.assemble();
    // assembler.save(args[1]);
    LLVMTargetRef target = LLVMGetTargetFromName("riscv32");
    LLVMTargetMachineRef tm = LLVMCreateTargetMachine(target, "riscv32", "generic-rv32", "", LLVMCodeGenLevelDefault,
        LLVMRelocDefault, LLVMCodeModelDefault);
    LLVMTargetMachineEmitToFile(tm, generator.getModule(), args[1].getBytes(), LLVMAssemblyFile, new byte[128]);
  }
}
