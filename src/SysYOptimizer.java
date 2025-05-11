import org.bytedeco.llvm.LLVM.*;
import static org.bytedeco.llvm.global.LLVM.*;

public abstract class SysYOptimizer {
  protected LLVMModuleRef mod;

  public SysYOptimizer(LLVMModuleRef mod) {
    this.mod = mod;
  }

  public void printModule() {
    LLVMDumpModule(mod);
  }

  public LLVMModuleRef getModule() {
    return mod;
  }

  public abstract void optimize();

}
