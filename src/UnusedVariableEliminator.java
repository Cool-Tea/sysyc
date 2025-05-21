import org.bytedeco.llvm.LLVM.*;
import static org.bytedeco.llvm.global.LLVM.*;

import java.util.*;

public class UnusedVariableEliminator extends Optimizer {
  private HashMap<String, Integer> useCount = new HashMap<>();

  public UnusedVariableEliminator(LLVMModuleRef mod) {
    super(mod);
  }

  @Override
  public void optimize() {
    modified = false;
    for (LLVMValueRef func = LLVMGetFirstFunction(mod); func != null; func = LLVMGetNextFunction(func)) {
      collectStmts(func);
      eraseAll(func);
    }
  }

  private void collectStmts(LLVMValueRef func) {
    useCount.clear();
    for (LLVMBasicBlockRef block = LLVMGetFirstBasicBlock(func); block != null; block = LLVMGetNextBasicBlock(block)) {
      for (LLVMValueRef inst = LLVMGetFirstInstruction(block); inst != null; inst = LLVMGetNextInstruction(inst)) {
        int opcode = LLVMGetInstructionOpcode(inst);
        if (opcode == LLVMAlloca) {
          useCount.put(getName(inst), 0);
        } else if (opcode == LLVMLoad) {
          LLVMValueRef opr = LLVMGetOperand(inst, 0);
          if (isGlobal(opr))
            continue;
          String name = getName(opr);
          int count = useCount.get(name);
          useCount.put(name, count + 1);
        }
      }
    }
  }

  private void eraseAll(LLVMValueRef func) {
    for (LLVMBasicBlockRef block = LLVMGetLastBasicBlock(func); block != null; block = LLVMGetPreviousBasicBlock(
        block)) {
      LLVMValueRef prev = null;
      for (LLVMValueRef inst = LLVMGetLastInstruction(block); inst != null; inst = prev) {
        prev = LLVMGetPreviousInstruction(inst);

        int opcode = LLVMGetInstructionOpcode(inst);
        String name = null;
        if (opcode == LLVMAlloca) {
          name = getName(inst);
        } else if (opcode == LLVMStore) {
          LLVMValueRef target = LLVMGetOperand(inst, 1);
          if (!isGlobal(target))
            name = getName(target);
        }
        if (name != null) {
          if (name.isEmpty() || useCount.get(name) == 0) {
            LLVMInstructionEraseFromParent(inst);
            modified = true;
          }
        }
      }
    }
  }

  private static String getName(LLVMValueRef value) {
    return LLVMGetValueName(value).getString();
  }

  public static boolean isGlobal(LLVMValueRef value) {
    return LLVMIsAGlobalVariable(value) != null;
  }

}
