import org.bytedeco.llvm.LLVM.LLVMValueRef;

public class SysYRiscVAllocator implements SysYRegisterAllocator {

  @Override
  public int getStackSize() {
    return 0;
  }

  @Override
  public boolean isRegister(LLVMValueRef value) {
    return false;
  }

  @Override
  public String getRegister(LLVMValueRef value) {
    return null;
  }

}
