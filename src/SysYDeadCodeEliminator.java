import org.bytedeco.llvm.LLVM.*;
import static org.bytedeco.llvm.global.LLVM.*;

public class SysYDeadCodeEliminator extends SysYOptimizer {

  public SysYDeadCodeEliminator(LLVMModuleRef mod) {
    super(mod);
  }

  private static boolean hasSideEffect(LLVMValueRef inst) {
    int opcode = LLVMGetInstructionOpcode(inst);
    switch (opcode) {
      case LLVMStore:
      case LLVMBr:
      case LLVMRet:
        return true;
      default:
        return false;
    }
  }

  @Override
  public void optimize() {
    for (LLVMValueRef func = LLVMGetFirstFunction(mod); func != null; func = LLVMGetNextFunction(func)) {
      for (LLVMBasicBlockRef block = LLVMGetFirstBasicBlock(func); block != null; block = LLVMGetNextBasicBlock(
          block)) {
        LLVMValueRef prev = null;
        for (LLVMValueRef inst = LLVMGetLastInstruction(block); inst != null; inst = prev) {
          prev = LLVMGetPreviousInstruction(inst);

          if (!hasSideEffect(inst) && LLVMGetFirstUse(inst) == null) {
            LLVMInstructionEraseFromParent(inst);
          }
        }
      }
    }
  }

}
