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
  private SysYRiscVAllocator allocator = new SysYRiscVAllocator();

  public SysYAssembler(LLVMModuleRef mod) {
    this.mod = mod;
  }

  public void save(String filePath) {
    Path path = Path.of(filePath);
    try (BufferedWriter writer = Files.newBufferedWriter(path, StandardOpenOption.CREATE,
        StandardOpenOption.TRUNCATE_EXISTING,
        StandardOpenOption.WRITE)) {
      writer.write(asmBuffer.toString());
    } catch (IOException e) {
      e.printStackTrace();
    }
  }

  public void assemble() {
    for (LLVMValueRef globl = LLVMGetFirstGlobal(mod); globl != null; globl = LLVMGetNextGlobal(globl)) {
      assembleGlobal(globl);
    }

    for (LLVMValueRef func = LLVMGetFirstFunction(mod); func != null; func = LLVMGetNextFunction(func)) {
      assembleFunction(func);
    }
  }

  private static String getName(LLVMValueRef value) {
    return LLVMGetValueName(value).getString();
  }

  private void assembleGlobal(LLVMValueRef globl) {
    String name = getName(globl);
    long value = LLVMConstIntGetSExtValue(LLVMGetInitializer(globl));
    asmBuffer.append("  .data\n").append(name).append(":\n").append("  .word ").append(value).append("\n");
  }

  private void opN(String inst, String dest, String... srcs) {
    asmBuffer.append(String.format("  %s %s", inst, dest));
    for (String src : srcs) {
      asmBuffer.append(String.format(", %s", src));
    }
    asmBuffer.append("\n");
  }

  private static boolean isGlobal(LLVMValueRef value) {
    return LLVMIsAGlobalVariable(value) != null;
  }

  private static boolean isConstant(LLVMValueRef value) {
    return LLVMIsAConstantInt(value) != null;
  }

  private static long getConstantValue(LLVMValueRef value) {
    return LLVMConstIntGetSExtValue(value);
  }

  private void assembleFunction(LLVMValueRef func) {
    allocator.scanFunction(func);

    String funcName = getName(func);
    asmBuffer.append("  .text\n").append("  .global ").append(funcName).append("\n").append(funcName).append(":\n");
    opN("addi", "sp", "sp", String.valueOf(-allocator.getStackSize()));

    for (LLVMValueRef inst : allocator.getInstructions()) {
      allocator.setCurrentInstruction(inst);
      int line = allocator.getCurrentLine();
      if (line == allocator.getCurrentBlockRange().begin) {
        String blockName = allocator.getCurrentBlockName();
        asmBuffer.append(blockName).append(":\n");
      }

      int opcode = LLVMGetInstructionOpcode(inst);
      switch (opcode) {
        case LLVMAlloca:
          break;

        case LLVMStore:
          asmStore(inst);
          break;

        case LLVMLoad:
          asmLoad(inst);
          break;

        case LLVMICmp:
          asmIcmp(inst);
          break;

        case LLVMZExt:
          asmZExt(inst);
          break;

        case LLVMBr:
          asmBr(inst);
          break;

        case LLVMAdd:
        case LLVMSub:
        case LLVMMul:
        case LLVMSDiv:
        case LLVMSRem:
        case LLVMXor:
          asmBinary(inst);
          break;

        case LLVMRet:
          asmReturn(inst);
          break;

        default:
          throw new RuntimeException("Unknown opcode.");
      }
    }

  }

  private void asmStore(LLVMValueRef inst) {
    LLVMValueRef value = LLVMGetOperand(inst, 0);
    LLVMValueRef target = LLVMGetOperand(inst, 1);
    String targetName = getName(target);

    String reg = allocator.allocate(value);
    if (isConstant(value)) {
      long v = getConstantValue(value);
      opN("li", reg, String.valueOf(v));
    }

    if (isGlobal(target)) {
      opN("sw", reg, targetName, "gp");
    } else if (allocator.isInRegister(target)) {
      opN("mv", allocator.getRegister(target), reg);
    } else {
      opN("sw", reg, String.format("%d(sp)", allocator.getSpOffset(target)));
    }
  }

  private void asmLoad(LLVMValueRef inst) {
    LLVMValueRef to = inst;
    LLVMValueRef from = LLVMGetOperand(inst, 0);

    String reg = allocator.allocate(to);

    if (isGlobal(from)) {
      opN("lw", reg, getName(from));
    } else if (allocator.isInRegister(from)) {
      opN("mv", reg, allocator.getRegister(from));
    } else {
      opN("lw", reg, String.format("%d(sp)", allocator.getSpOffset(from)));
    }
  }

  private void asmIcmp(LLVMValueRef inst) {
    LLVMValueRef to = inst;
    LLVMValueRef lhs = LLVMGetOperand(inst, 0);
    LLVMValueRef rhs = LLVMGetOperand(inst, 1);

    String lreg = allocator.allocate(lhs);
    String rreg = allocator.allocate(rhs);
    String treg = allocator.allocate(to);

    if (isConstant(lhs)) {
      long v = getConstantValue(lhs);
      opN("li", lreg, String.valueOf(v));
    } else if (isConstant(rhs)) {
      long v = getConstantValue(rhs);
      opN("li", rreg, String.valueOf(v));
    }

    int pred = LLVMGetICmpPredicate(inst);
    switch (pred) {
      case LLVMIntEQ:
        opN("xor", treg, lreg, rreg);
        opN("seqz", treg, treg);
        break;

      case LLVMIntNE:
        opN("xor", treg, lreg, rreg);
        opN("snez", treg, treg);
        break;

      case LLVMIntSGT:
        opN("slt", treg, rreg, lreg);
        break;

      case LLVMIntSGE:
        opN("slt", treg, lreg, rreg);
        opN("xori", treg, treg, "1");
        break;

      case LLVMIntSLT:
        opN("slt", treg, lreg, rreg);
        break;

      case LLVMIntSLE:
        opN("slt", treg, rreg, lreg);
        opN("xori", treg, treg, "1");
        break;

      default:
        throw new RuntimeException("Unknown icmp predicate.");
    }
  }

  private void asmZExt(LLVMValueRef inst) {
    LLVMValueRef to = inst;
    LLVMValueRef from = LLVMGetOperand(inst, 0);

    String freg = allocator.allocate(from);
    String treg = allocator.allocate(to);

    opN("mv", treg, freg);
  }

  private void asmBr(LLVMValueRef inst) {
    int numop = LLVMGetNumOperands(inst);
    if (numop == 1) {
      LLVMBasicBlockRef to = LLVMValueAsBasicBlock(LLVMGetOperand(inst, 0));
      String name = LLVMGetBasicBlockName(to).getString();
      opN("j", name);
    } else {
      LLVMValueRef cond = LLVMGetOperand(inst, 0);
      LLVMBasicBlockRef elze = LLVMValueAsBasicBlock(LLVMGetOperand(inst, 1));
      LLVMBasicBlockRef then = LLVMValueAsBasicBlock(LLVMGetOperand(inst, 2));
      String elzeName = LLVMGetBasicBlockName(elze).getString();
      String thenName = LLVMGetBasicBlockName(then).getString();

      String reg = allocator.allocate(cond);
      opN("beqz", reg, elzeName);
      opN("j", thenName);
    }
  }

  private void asmBinary(LLVMValueRef inst) {
    LLVMValueRef to = inst;
    LLVMValueRef lhs = LLVMGetOperand(inst, 0);
    LLVMValueRef rhs = LLVMGetOperand(inst, 1);

    String lreg = allocator.allocate(lhs);
    String rreg = allocator.allocate(rhs);
    String treg = allocator.allocate(to);

    if (isConstant(lhs)) {
      long v = getConstantValue(lhs);
      opN("li", lreg, String.valueOf(v));
    } else if (isConstant(rhs)) {
      long v = getConstantValue(rhs);
      opN("li", rreg, String.valueOf(v));
    }

    int opcode = LLVMGetInstructionOpcode(inst);
    switch (opcode) {
      case LLVMAdd:
        opN("add", treg, lreg, rreg);
        break;

      case LLVMSub:
        opN("sub", treg, lreg, rreg);
        break;

      case LLVMMul:
        opN("mul", treg, lreg, rreg);
        break;

      case LLVMSDiv:
        opN("div", treg, lreg, rreg);
        break;

      case LLVMSRem:
        opN("rem", treg, lreg, rreg);
        break;

      case LLVMXor:
        opN("xor", treg, lreg, rreg);
        break;

      default:
        throw new RuntimeException("Unknown opcode.");
    }
  }

  private void asmReturn(LLVMValueRef inst) {
    LLVMValueRef value = LLVMGetOperand(inst, 0);
    String reg = allocator.allocate(value);

    if (isConstant(value)) {
      long v = getConstantValue(value);
      opN("li", "a0", String.valueOf(v));
    } else {
      opN("mv", "a0", reg);
    }

    opN("addi", "sp", "sp", String.valueOf(allocator.getStackSize()));
    opN("li", "a7", "93");
    asmBuffer.append("  ecall\n");
  }
}
