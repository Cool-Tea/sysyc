import org.bytedeco.llvm.LLVM.*;

import static org.bytedeco.llvm.global.LLVM.*;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

public class SysYAssembler {
  private LLVMModuleRef mod;
  private StringBuilder asmBuffer = new StringBuilder();
  private SysYRegisterAllocator allocator;

  public SysYAssembler(LLVMModuleRef mod) {
    this.mod = mod;
    allocator = new SysYRiscVAllocator();
  }

  public void save(String filePath) {
    Path path = Path.of(filePath);
    try (BufferedWriter writer = Files.newBufferedWriter(path, StandardOpenOption.CREATE_NEW,
        StandardOpenOption.WRITE)) {
      writer.write(asmBuffer.toString());
    } catch (IOException e) {
      e.printStackTrace();
    }
  }

  private String assembleGlobal(LLVMValueRef globl) {
    String name = LLVMGetValueName(globl).toString();
    long init = LLVMConstIntGetSExtValue(LLVMGetInitializer(globl));
    return String.format("  .data\n%s:\n  .word %ld\n", name, init);
  }

  private String opN(String op, String dest, String... operands) {
    StringBuilder sb = new StringBuilder();
    sb.append(String.format("  %s %s", op, dest));
    for (String opr : operands) {
      sb.append(String.format(", %s", opr));
    }
    sb.append('\n');
    return sb.toString();
  }

  private String assembleInstruction(LLVMValueRef inst) {
    StringBuilder sb = new StringBuilder();

    int opcode = LLVMGetInstructionOpcode(inst);
    switch (opcode) {
      case LLVMRet:
        LLVMValueRef ret = LLVMGetOperand(inst, 0);
        if (LLVMIsAConstant(ret) != null) {
          long value = LLVMConstIntGetSExtValue(ret);
          sb.append(opN("li", "a0", String.valueOf(value)));
        } else {
          sb.append(opN("mv", "a0", allocator.getRegister(ret)));
        }
        sb.append(opN("subi", "sp", "sp", String.valueOf(allocator.getStackSize())));
        sb.append(opN("li", "a7", "93"));
        sb.append("  ecall\n");
        break;

      default:
        throw new RuntimeException(String.format("Unknown instruction %d.", opcode));
    }
    return sb.toString();
  }

  private String assembleBlock(LLVMBasicBlockRef block) {
    StringBuilder sb = new StringBuilder();
    String name = LLVMGetBasicBlockName(block).toString();
    sb.append(String.format("%s:\n", name));

    for (LLVMValueRef inst = LLVMGetFirstInstruction(block); inst != null; inst = LLVMGetNextInstruction(inst)) {
      sb.append(assembleInstruction(inst));
    }

    return sb.toString();
  }

  private String assembleFunction(LLVMValueRef func) {
    StringBuilder sb = new StringBuilder();
    String name = LLVMGetValueName(func).toString();
    sb.append(String.format("  .text\n  .globl %s\n%s:\n%s", name, name,
        opN("addi", "sp", "sp", String.valueOf(allocator.getStackSize()))));

    for (LLVMBasicBlockRef block = LLVMGetFirstBasicBlock(func); block != null; block = LLVMGetNextBasicBlock(block)) {
      sb.append(assembleBlock(block));
    }

    return sb.toString();
  }

  public void assemble() {
    for (LLVMValueRef globl = LLVMGetFirstGlobal(mod); globl != null; globl = LLVMGetNextGlobal(globl)) {
      asmBuffer.append(assembleGlobal(globl));
    }

    for (LLVMValueRef func = LLVMGetFirstFunction(mod); func != null; func = LLVMGetNextFunction(func)) {
      asmBuffer.append(assembleFunction(func));
    }
  }
}
