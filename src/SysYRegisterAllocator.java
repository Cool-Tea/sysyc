import org.bytedeco.llvm.LLVM.LLVMValueRef;

public interface SysYRegisterAllocator {
  int getStackSize();

  boolean isRegister(LLVMValueRef value);

  String getRegister(LLVMValueRef value);
}
