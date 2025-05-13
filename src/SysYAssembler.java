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

  private void assembleFunction(LLVMValueRef func) {
    allocator.scanFunction(func);

    String funcName = getName(func);
    asmBuffer.append("  .text\n").append("  .global ").append(funcName).append("\n").append(funcName).append(":\n");
    opN("addi", "sp", "sp", String.valueOf(-allocator.getStackSize()));

    int line = 0;
    for (LLVMBasicBlockRef block = LLVMGetFirstBasicBlock(func); block != null; block = LLVMGetNextBasicBlock(block)) {
      String blockName = LLVMGetBasicBlockName(block).getString();
      asmBuffer.append(blockName).append(":\n");

      for (LLVMValueRef inst = LLVMGetFirstInstruction(block); inst != null; inst = LLVMGetNextInstruction(inst)) {
        line++;
        allocator.setLine(line);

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
  }

  private void asmStore(LLVMValueRef inst) {
    LLVMValueRef value = LLVMGetOperand(inst, 0);
    LLVMValueRef target = LLVMGetOperand(inst, 1);
    String targetName = getName(target);

    String[] res = allocator.allocate(value);
    asmBuffer.append(res[1]);

    if (SysYRiscVAllocator.isGlobal(target)) {
      opN("sw", res[0], targetName, "gp");
    } else {
      String[] tres = allocator.allocate(target);
      asmBuffer.append(tres[1]);
      opN("mv", tres[0], res[0]);
    }
  }

  private void asmLoad(LLVMValueRef inst) {
    LLVMValueRef to = inst;
    LLVMValueRef from = LLVMGetOperand(inst, 0);

    String[] fres = allocator.allocate(from);
    asmBuffer.append(fres[1]);

    String[] tres = allocator.allocate(to);
    asmBuffer.append(tres[1]);

    opN("mv", tres[0], fres[0]);
  }

  private void asmIcmp(LLVMValueRef inst) {
    LLVMValueRef to = inst;
    LLVMValueRef lhs = LLVMGetOperand(inst, 0);
    LLVMValueRef rhs = LLVMGetOperand(inst, 1);

    String[] lres = allocator.allocate(lhs);
    String[] rres = allocator.allocate(rhs);
    String[] tres = allocator.allocate(to);

    asmBuffer.append(lres[1]).append(rres[1]).append(tres[1]);

    int pred = LLVMGetICmpPredicate(inst);
    switch (pred) {
      case LLVMIntEQ:
        opN("xor", tres[0], lres[0], rres[0]);
        opN("seqz", tres[0], tres[0]);
        break;

      case LLVMIntNE:
        opN("xor", tres[0], lres[0], rres[0]);
        opN("snez", tres[0], tres[0]);
        break;

      case LLVMIntSGT:
        opN("slt", tres[0], rres[0], lres[0]);
        break;

      case LLVMIntSGE:
        opN("slt", tres[0], lres[0], rres[0]);
        opN("xori", tres[0], tres[0], "1");
        break;

      case LLVMIntSLT:
        opN("slt", tres[0], lres[0], rres[0]);
        break;

      case LLVMIntSLE:
        opN("slt", tres[0], rres[0], lres[0]);
        opN("xori", tres[0], tres[0], "1");
        break;

      default:
        throw new RuntimeException("Unknown icmp predicate.");
    }
  }

  private void asmZExt(LLVMValueRef inst) {
    LLVMValueRef to = inst;
    LLVMValueRef from = LLVMGetOperand(inst, 0);
    String[] fres = allocator.allocate(from);
    asmBuffer.append(fres[1]);

    String[] tres = allocator.allocate(to);
    asmBuffer.append(tres[1]);

    opN("mv", tres[0], fres[0]);
  }

  private void asmBr(LLVMValueRef inst) {
    asmBuffer.append(allocator.spillNeeded());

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

      String[] res = allocator.allocate(cond);
      asmBuffer.append(res[1]);

      opN("beqz", res[0], elzeName);
      opN("j", thenName);
    }
  }

  private void asmBinary(LLVMValueRef inst) {
    LLVMValueRef to = inst;
    LLVMValueRef lhs = LLVMGetOperand(inst, 0);
    LLVMValueRef rhs = LLVMGetOperand(inst, 1);

    String[] lres = allocator.allocate(lhs);
    String[] rres = allocator.allocate(rhs);
    String[] tres = allocator.allocate(to);

    asmBuffer.append(lres[1]).append(rres[1]).append(tres[1]);

    int opcode = LLVMGetInstructionOpcode(inst);
    switch (opcode) {
      case LLVMAdd:
        opN("add", tres[0], lres[0], rres[0]);
        break;

      case LLVMSub:
        opN("sub", tres[0], lres[0], rres[0]);
        break;

      case LLVMMul:
        opN("mul", tres[0], lres[0], rres[0]);
        break;

      case LLVMSDiv:
        opN("div", tres[0], lres[0], rres[0]);
        break;

      case LLVMSRem:
        opN("rem", tres[0], lres[0], rres[0]);
        break;

      case LLVMXor:
        opN("xor", tres[0], lres[0], rres[0]);
        break;

      default:
        throw new RuntimeException("Unknown opcode.");
    }
  }

  private void asmReturn(LLVMValueRef inst) {
    LLVMValueRef value = LLVMGetOperand(inst, 0);
    String[] res = allocator.allocate(value);
    asmBuffer.append(res[1]);
    opN("mv", "a0", res[0]);
    opN("addi", "sp", "sp", String.valueOf(allocator.getStackSize()));
    opN("li", "a7", "93");
    asmBuffer.append("  ecall\n");
    allocator.spillNeeded();
  }
}
