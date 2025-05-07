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
  private SysYRiscVAllocator allocator = null;

  public SysYAssembler(LLVMModuleRef mod) {
    this.mod = mod;
  }

  public void save(String filePath) {
    Path path = Path.of(filePath);
    try (BufferedWriter writer = Files.newBufferedWriter(path, StandardOpenOption.CREATE,
        StandardOpenOption.WRITE)) {
      writer.write(asmBuffer.toString());
    } catch (IOException e) {
      e.printStackTrace();
    }
  }

  private String assembleGlobal(LLVMValueRef globl) {
    String name = LLVMGetValueName(globl).getString();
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

  private String asmRet(LLVMValueRef retV) {
    StringBuilder sb = new StringBuilder();
    if (LLVMIsAConstant(retV) != null) {
      long value = LLVMConstIntGetSExtValue(retV);
      sb.append(opN("li", "a0", String.valueOf(value)));
    } else if (LLVMIsAGlobalVariable(retV) != null) {
      String name = LLVMGetValueName(retV).getString();
      sb.append(opN("la", "a0", name));
    } else {
      if (!allocator.isActive(retV)) {
        sb.append(allocator.allocate(retV));
      }
      String regname = allocator.getVarRegister(retV);
      sb.append(opN("mv", "a0", regname));
    }
    sb.append(opN("addi", "sp", "sp", String.valueOf(allocator.getStackSize())));
    sb.append(opN("li", "a7", "93"));
    sb.append("  ecall\n");
    return sb.toString();
  }

  private String assembleInstruction(LLVMValueRef inst) {
    StringBuilder sb = new StringBuilder();

    int opcode = LLVMGetInstructionOpcode(inst);
    switch (opcode) {
      case LLVMRet:
        LLVMValueRef ret = LLVMGetOperand(inst, 0);
        sb.append(asmRet(ret));
        break;

      // TODO:

      default:
        throw new RuntimeException(String.format("Unknown instruction %d.", opcode));
    }
    return sb.toString();
  }

  private String assembleBlock(LLVMBasicBlockRef block) {
    StringBuilder sb = new StringBuilder();
    String name = LLVMGetBasicBlockName(block).getString();
    sb.append(String.format("%s:\n", name));

    for (LLVMValueRef inst = LLVMGetFirstInstruction(block); inst != null; inst = LLVMGetNextInstruction(inst)) {
      sb.append(assembleInstruction(inst));
    }

    return sb.toString();
  }

  private String assembleFunction(LLVMValueRef func) {
    SysYRiscVAllocator prev = allocator;
    allocator = new SysYRiscVAllocator(func);

    StringBuilder sb = new StringBuilder();
    String name = LLVMGetValueName(func).getString();
    sb.append("  .text\n").append(String.format("  .globl %s\n", name)).append(String.format("%s:\n", name));
    sb.append(
        opN("addi", "sp", "sp", String.valueOf(-allocator.getStackSize())));
    sb.append(
        opN("addi", "s0", "sp", String.valueOf(allocator.getStackSize())));

    for (LLVMBasicBlockRef block = LLVMGetFirstBasicBlock(func); block != null; block = LLVMGetNextBasicBlock(block)) {
      sb.append(assembleBlock(block));
    }

    allocator = prev;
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
