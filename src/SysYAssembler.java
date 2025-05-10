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
    return String.format("  .data\n%s:\n  .word %d\n", name, init);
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
      sb.append(opN("lw", "a0", name));
    } else {
      String res[] = allocator.allocateLoad(retV);
      sb.append(res[1]);
      sb.append(opN("mv", "a0", res[0]));
    }
    // TODO: restore s0
    sb.append(opN("addi", "sp", "sp", String.valueOf(allocator.getStackSize())));
    sb.append(opN("li", "a7", "93"));
    sb.append("  ecall\n");
    return sb.toString();
  }

  private String asmStore(LLVMValueRef target, LLVMValueRef value) {
    StringBuilder sb = new StringBuilder();
    String[] res = allocator.allocateLoad(value);
    sb.append(res[1]);
    if (LLVMIsAGlobalVariable(target) != null) {
      String name = LLVMGetValueName(target).getString();
      sb.append(opN("sw", res[0], name, "gp"));
    } else {
      sb.append(opN("sw", res[0], String.format("%d(s0)", -allocator.getVarStackOffset(target))));
    }
    return sb.toString();
  }

  private String asmLoad(LLVMValueRef target, LLVMValueRef ptr) {
    String[] res = allocator.allocateLoad(ptr);
    allocator.setOwn(res[0], target);
    return res[1];
  }

  private String asmBinary(int opcode, LLVMValueRef result, LLVMValueRef lhs, LLVMValueRef rhs) {
    StringBuilder sb = new StringBuilder();
    String[] lres = allocator.allocateLoad(lhs);
    String[] rres = allocator.allocateLoad(rhs);
    String[] resRes = allocator.allocate(result);
    sb.append(lres[1]).append(rres[1]).append(resRes[1]);
    switch (opcode) {
      case LLVMAdd:
        sb.append(opN("add", resRes[0], lres[0], rres[0]));
        break;
      case LLVMSub:
        sb.append(opN("sub", resRes[0], lres[0], rres[0]));
        break;
      case LLVMMul:
        sb.append(opN("mul", resRes[0], lres[0], rres[0]));
        break;
      case LLVMSDiv:
        sb.append(opN("div", resRes[0], lres[0], rres[0]));
        break;
      case LLVMSRem:
        sb.append(opN("rem", resRes[0], lres[0], rres[0]));
        break;
      case LLVMXor:
        sb.append(opN("xor", resRes[0], lres[0], rres[0]));
        break;
      default:
        throw new RuntimeException(String.format("Unknown instruction %d.", opcode));
    }
    return sb.toString();
  }

  private String asmIcmp(int pred, LLVMValueRef result, LLVMValueRef lhs, LLVMValueRef rhs) {
    StringBuilder sb = new StringBuilder();
    String[] lres = allocator.allocateLoad(lhs);
    String[] rres = allocator.allocateLoad(rhs);
    String[] resRes = allocator.allocate(result);
    sb.append(lres[1]).append(rres[1]).append(resRes[1]);
    switch (pred) {
      case LLVMIntEQ:
        sb.append(opN("sub", resRes[0], lres[0], rres[0]));
        sb.append(opN("seqz", resRes[0], resRes[0]));
        break;
      case LLVMIntNE:
        sb.append(opN("sub", resRes[0], lres[0], rres[0]));
        sb.append(opN("snez", resRes[0], resRes[0]));
        break;
      case LLVMIntSLT:
        sb.append(opN("slt", resRes[0], lres[0], rres[0]));
        break;
      case LLVMIntSGT:
        sb.append(opN("sub", resRes[0], lres[0], rres[0]));
        sb.append(opN("sgtz", resRes[0], resRes[0]));
        break;
      case LLVMIntSLE:
        sb.append(opN("sub", resRes[0], lres[0], rres[0]));
        sb.append(opN("sgtz", resRes[0], resRes[0]));
        sb.append(opN("seqz", resRes[0], resRes[0]));
        break;
      case LLVMIntSGE:
        sb.append(opN("slt", resRes[0], lres[0], rres[0]));
        sb.append(opN("seqz", resRes[0], resRes[0]));
        break;

      default:
        break;
    }
    return sb.toString();
  }

  private String assembleInstruction(LLVMValueRef inst) {
    StringBuilder sb = new StringBuilder();

    int opcode = LLVMGetInstructionOpcode(inst);
    switch (opcode) {
      case LLVMRet: {
        LLVMValueRef ret = LLVMGetOperand(inst, 0);
        sb.append(asmRet(ret));
        break;
      }

      case LLVMAlloca:
        break;

      case LLVMStore: {
        LLVMValueRef value = LLVMGetOperand(inst, 0);
        LLVMValueRef target = LLVMGetOperand(inst, 1);
        sb.append(asmStore(target, value));
        break;
      }

      case LLVMLoad: {
        LLVMValueRef ptr = LLVMGetOperand(inst, 0);
        LLVMValueRef target = inst;
        sb.append(asmLoad(target, ptr));
        break;
      }

      case LLVMBr: {
        int opnum = LLVMGetNumOperands(inst);
        if (opnum == 1) {
          LLVMBasicBlockRef dest = LLVMValueAsBasicBlock(LLVMGetOperand(inst, 0));
          String name = LLVMGetBasicBlockName(dest).getString();
          sb.append(opN("j", name));
        } else {
          LLVMValueRef cond = LLVMGetOperand(inst, 0);
          String[] res = allocator.allocateLoad(cond);
          sb.append(res[1]);

          LLVMBasicBlockRef success = LLVMValueAsBasicBlock(LLVMGetOperand(inst, 2));
          String succName = LLVMGetBasicBlockName(success).getString();
          LLVMBasicBlockRef failure = LLVMValueAsBasicBlock(LLVMGetOperand(inst, 1));
          String failName = LLVMGetBasicBlockName(failure).getString();
          sb.append(opN("beqz", res[0], failName));
          sb.append(opN("j", succName));
        }
        break;
      }

      case LLVMZExt: {
        LLVMValueRef rhs = LLVMGetOperand(inst, 0);
        allocator.setOwn(allocator.getVarRegister(rhs), inst);
        break;
      }

      case LLVMICmp: {
        int pred = LLVMGetICmpPredicate(inst);
        LLVMValueRef lhs = LLVMGetOperand(inst, 0);
        LLVMValueRef rhs = LLVMGetOperand(inst, 1);
        sb.append(asmIcmp(pred, inst, lhs, rhs));
        break;
      }

      case LLVMAdd:
      case LLVMSub:
      case LLVMMul:
      case LLVMSDiv:
      case LLVMSRem:
      case LLVMXor: {
        LLVMValueRef lhs = LLVMGetOperand(inst, 0);
        LLVMValueRef rhs = LLVMGetOperand(inst, 1);
        sb.append(asmBinary(opcode, inst, lhs, rhs));
        break;
      }

      default:
        throw new RuntimeException(String.format("Unknown instruction %d.", opcode));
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
    // TODO: Save s0 before reset it
    sb.append(
        opN("addi", "s0", "sp", String.valueOf(allocator.getStackSize())));

    for (LLVMBasicBlockRef block = LLVMGetFirstBasicBlock(func); block != null; block = LLVMGetNextBasicBlock(block)) {
      name = LLVMGetBasicBlockName(block).getString();
      sb.append(String.format("%s:\n", name));
      for (LLVMValueRef inst = LLVMGetFirstInstruction(block); inst != null; inst = LLVMGetNextInstruction(inst)) {
        sb.append(assembleInstruction(inst));
      }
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
