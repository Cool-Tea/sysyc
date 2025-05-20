import org.bytedeco.llvm.LLVM.*;
import static org.bytedeco.llvm.global.LLVM.*;

import org.bytedeco.javacpp.BytePointer;

public abstract class SysYOptimizer {
  protected LLVMModuleRef mod;

  public SysYOptimizer(LLVMModuleRef mod) {
    this.mod = mod;
  }

  public void printModule() {
    LLVMDumpModule(mod);
  }

  public void save(String path) {
    BytePointer err = new BytePointer();
    LLVMPrintModuleToFile(mod, path, err);
  }

  public LLVMModuleRef getModule() {
    return mod;
  }

  public abstract void optimize();

}
