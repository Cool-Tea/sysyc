import org.bytedeco.llvm.LLVM.*;
import static org.bytedeco.llvm.global.LLVM.*;

import java.util.HashMap;

public class SysYConstPropagator extends SysYOptimizer {
  private HashMap<String, LLVMValueRef> globlConstMap = new HashMap<>();

  public SysYConstPropagator(LLVMModuleRef mod) {
    super(mod);
    for (LLVMValueRef globl = LLVMGetFirstGlobal(mod); globl != null; globl = LLVMGetNextGlobal(globl)) {
      LLVMValueRef init = LLVMGetInitializer(globl);
      globlConstMap.put(getName(globl), init);
    }
  }

  @Override
  public void optimize() {
    for (LLVMValueRef func = LLVMGetFirstFunction(mod); func != null; func = LLVMGetNextFunction(func)) {
      propagateFunctionConsts(func);
    }
  }

  private static boolean isConstant(LLVMValueRef value) {
    return LLVMIsAConstantInt(value) != null;
  }

  private static boolean isGlobal(LLVMValueRef value) {
    return LLVMIsAGlobalVariable(value) != null;
  }

  private static String getName(LLVMValueRef value) {
    return LLVMGetValueName(value).getString();
  }

  private static boolean isFoldable(LLVMValueRef inst) {
    int opcode = LLVMGetInstructionOpcode(inst);
    switch (opcode) {
      case LLVMZExt: {
        LLVMValueRef val = LLVMGetOperand(inst, 0);
        return isConstant(val);
      }
      case LLVMAdd:
      case LLVMSub:
      case LLVMMul:
      case LLVMSDiv:
      case LLVMSRem:
      case LLVMXor:
      case LLVMICmp: {
        LLVMValueRef lhs = LLVMGetOperand(inst, 0);
        LLVMValueRef rhs = LLVMGetOperand(inst, 1);
        return isConstant(lhs) && isConstant(rhs);
      }
      default:
        return false;
    }
  }

  private static LLVMValueRef foldInstruction(LLVMValueRef inst) {
    int opcode = LLVMGetInstructionOpcode(inst);

    if (opcode == LLVMZExt) {
      LLVMValueRef opr = LLVMGetOperand(inst, 0);
      long val = LLVMConstIntGetZExtValue(opr);
      return LLVMConstInt(LLVMInt32Type(), val, 0);
    }

    LLVMValueRef lhs = LLVMGetOperand(inst, 0);
    LLVMValueRef rhs = LLVMGetOperand(inst, 1);

    long lval = LLVMConstIntGetSExtValue(lhs);
    long rval = LLVMConstIntGetSExtValue(rhs);
    long result = 0;

    switch (opcode) {
      case LLVMAdd:
        result = lval + rval;
        break;
      case LLVMSub:
        result = lval - rval;
        break;
      case LLVMMul:
        result = lval * rval;
        break;
      case LLVMSDiv:
        result = lval / rval;
        break;
      case LLVMSRem:
        result = lval % rval;
        break;
      case LLVMXor:
        result = lval ^ rval;
        break;
      case LLVMICmp: {
        int pred = LLVMGetICmpPredicate(inst);
        switch (pred) {
          case LLVMIntEQ:
            result = lval == rval ? 1 : 0;
            break;
          case LLVMIntNE:
            result = lval != rval ? 1 : 0;
            break;
          case LLVMIntSLT:
            result = lval < rval ? 1 : 0;
            break;
          case LLVMIntSLE:
            result = lval <= rval ? 1 : 0;
            break;
          case LLVMIntSGT:
            result = lval > rval ? 1 : 0;
            break;
          case LLVMIntSGE:
            result = lval >= rval ? 1 : 0;
            break;
        }
        break;
      }
    }

    return LLVMConstInt(LLVMInt32Type(), result, 1);
  }

  private void propagateFunctionConsts(LLVMValueRef func) {
    for (LLVMBasicBlockRef block = LLVMGetFirstBasicBlock(func); block != null; block = LLVMGetNextBasicBlock(
        block)) {
      HashMap<String, LLVMValueRef> constMap = new HashMap<>();
      HashMap<String, Integer> storeMap = new HashMap<>();

      LLVMValueRef nextInst = null;
      for (LLVMValueRef inst = LLVMGetFirstInstruction(block); inst != null; inst = nextInst) {
        nextInst = LLVMGetNextInstruction(inst);

        int opcode = LLVMGetInstructionOpcode(inst);
        if (opcode == LLVMStore) {
          LLVMValueRef value = LLVMGetOperand(inst, 0);
          LLVMValueRef target = LLVMGetOperand(inst, 1);

          String name = getName(target);
          storeMap.put(name, storeMap.getOrDefault(name, 0) + 1);
          if (isGlobal(target)) {
            globlConstMap.put(name, null);
          } else {
            if (isConstant(value)) {
              constMap.put(name, value);
            } else {
              constMap.put(name, null);
            }
          }
        } else if (opcode == LLVMLoad) {
          LLVMValueRef from = LLVMGetOperand(inst, 0);
          LLVMValueRef constVal = constMap.get(getName(from));
          if (constVal == null) {
            constVal = globlConstMap.get(getName(from));
          }

          if (constVal != null) {
            LLVMReplaceAllUsesWith(inst, constVal);
            LLVMInstructionEraseFromParent(inst);
          }
        } else if (isFoldable(inst)) {
          LLVMValueRef constVal = foldInstruction(inst);
          constMap.put(getName(inst), constVal);
          LLVMReplaceAllUsesWith(inst, constVal);
          LLVMInstructionEraseFromParent(inst);
        }
      }

      // Remove extra store
      // for (LLVMValueRef inst = LLVMGetFirstInstruction(block); inst != null; inst =
      // nextInst) {
      // nextInst = LLVMGetNextInstruction(inst);

      // int opcode = LLVMGetInstructionOpcode(inst);
      // if (opcode == LLVMStore) {
      // LLVMValueRef target = LLVMGetOperand(inst, 1);
      // String name = getName(target);
      // int rest = storeMap.get(name);
      // if (rest > 1) {
      // LLVMInstructionEraseFromParent(inst);
      // storeMap.put(name, rest - 1);
      // }
      // }
      // }
    }
  }

}