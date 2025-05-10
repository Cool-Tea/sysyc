import org.bytedeco.llvm.LLVM.*;
import static org.bytedeco.llvm.global.LLVM.*;

import java.util.ArrayList;
import java.util.HashMap;

public class SysYRiscVAllocator {
  public static final String[] ALL_REGS = {
      "zero", "ra", "sp"/* reserved for stack */, "gp"/* reserved for global */, "tp", "t0"/* reserved for constant */,
      "t1", "t2", "s0", "s1", "a0",
      "a1", "a2", "a3",
      "a4", "a5",
      "a6", "a7",
      "s2", "s3", "s4", "s5", "s6", "s7", "s8", "s9", "s10", "s11", "t3", "t4", "t5", "t6"
  };

  public static final String[] VAR_REGS = {
      "ra", "tp", "t1", "t2", "s0", "s1", "a0", "a1", "a2", "a3", "a4", "a5", "a6", "a7", "s2", "s3", "s4", "s5",
      "s6", "s7", "s8", "s9", "s10", "s11", "t3", "t4", "t5",
  };

  public static final String STACK_REG = "sp";

  public static final String GLOBL_REG = "gp";

  public static final String CONST_REG = "t0";

  static class Variable {
    public LLVMValueRef value;
    public String name;
    public int begin;
    public int end;
    public int spOffset;
    public String reg;

    public Variable(int line, LLVMValueRef value) {
      this.value = value;
      this.name = getName(value);
      this.begin = this.end = line;
      this.reg = null;
    }
  }

  private HashMap<String, Variable> vars = new HashMap<>();
  private HashMap<String, Variable> registers = new HashMap<>();
  private int currentLine = 0;

  public SysYRiscVAllocator() {
    for (String reg : ALL_REGS) {
      registers.put(reg, null);
    }
  }

  public void scanFunction(LLVMValueRef func) {
    vars.clear();

    int line = 0;
    for (LLVMBasicBlockRef block = LLVMGetFirstBasicBlock(func); block != null; block = LLVMGetNextBasicBlock(block)) {
      for (LLVMValueRef inst = LLVMGetFirstInstruction(block); inst != null; inst = LLVMGetNextInstruction(inst)) {
        line++;

        if (hasResult(inst)) {
          Variable var = new Variable(line, inst);
          vars.put(var.name, var);
        }

        int opnum = LLVMGetNumOperands(inst);
        for (int i = 0; i < opnum; i++) {
          LLVMValueRef opr = LLVMGetOperand(inst, i);
          if (isLocal(opr)) {
            Variable var = vars.get(getName(opr));
            var.end = line;
          }
        }
      }
    }

    int offset = 0, stackSize = getStackSize();
    for (Variable var : vars.values()) {
      var.spOffset = stackSize - offset;
      offset += 4;
    }
  }

  public int getStackSize() {
    int size = vars.size() * 4;
    return size % 16 == 0 ? size : (size / 16 + 1) * 16;
  }

  public static boolean isGlobal(LLVMValueRef value) {
    return LLVMIsAGlobalVariable(value) != null;
  }

  public static boolean isConstant(LLVMValueRef value) {
    return LLVMIsAConstantInt(value) != null;
  }

  public static boolean isLabel(LLVMValueRef value) {
    return LLVMIsABasicBlock(value) != null;
  }

  public static boolean isLocal(LLVMValueRef value) {
    return !isGlobal(value) && !isConstant(value) && !isLabel(value);
  }

  public static boolean hasResult(LLVMValueRef inst) {
    return !getName(inst).isEmpty();
  }

  public static String getName(LLVMValueRef value) {
    return LLVMGetValueName(value).getString();
  }

  public static long getConstValue(LLVMValueRef value) {
    return LLVMConstIntGetSExtValue(value);
  }

  private static String opN(String inst, String dest, String... srcs) {
    StringBuilder code = new StringBuilder();
    code.append(String.format("  %s %s", inst, dest));
    for (String src : srcs) {
      code.append(String.format(", %s", src));
    }
    code.append("\n");
    return code.toString();
  }

  private String findEmptyRegister() {
    for (String reg : VAR_REGS) {
      if (registers.get(reg) == null)
        return reg;
    }
    return null;
  }

  private boolean isActive(LLVMValueRef value) {
    return vars.get(getName(value)).reg != null;
  }

  private void setActive(String reg, Variable value) {
    registers.put(reg, value);
    value.reg = reg;
  }

  private void setInactive(Variable value) {
    if (value == null)
      return;
    registers.put(value.reg, null);
    value.reg = null;
  }

  private void expireRegisters() {
    ArrayList<Variable> active = new ArrayList<>();
    for (Variable var : registers.values()) {
      if (var != null) {
        active.add(var);
      }
    }
    active.sort((lhs, rhs) -> {
      return lhs.end == rhs.end ? lhs.begin - rhs.begin : lhs.end - rhs.end;
    });

    for (Variable var : active) {
      if (var.end >= currentLine)
        break;
      setInactive(var);
    }
  }

  private String[] spillRegister() {
    Variable spill = null;
    for (Variable var : registers.values()) {
      if (var != null) {
        if (spill == null || spill.end < var.end) {
          spill = var;
        }
      }
    }

    String reg = spill.reg;
    String code = opN("sw", reg, String.format("%d(sp)", spill.spOffset));
    setInactive(spill);

    return new String[] { reg, code };
  }

  /**
   * Allocate new register and load value into it.
   * 
   * If value is a constant, use {@value #CONST_REG}.
   * Otherwise use {@link #VAR_REGS}
   * 
   * If value is already in the register, return that register.
   * 
   * @param value
   * @return [0]: register [1]: asmcode
   */
  public String[] allocateLoad(LLVMValueRef value) {
    if (isConstant(value)) {
      return new String[] { CONST_REG, opN("li", CONST_REG, String.valueOf(getConstValue(value))) };
    }

    if (isLocal(value) && isActive(value)) {
      return new String[] { getRegister(value), "" };
    }

    expireRegisters();

    StringBuilder code = new StringBuilder();

    String reg = findEmptyRegister();
    if (reg == null) {
      String[] res = spillRegister();
      reg = res[0];
      code.append(res[1]);
    }

    String name = getName(value);
    if (isGlobal(value)) {
      code.append(opN("lw", reg, name));
    } else {
      Variable var = vars.get(name);
      code.append(opN("lw", reg, String.format("%d(sp)", var.spOffset)));
      setActive(reg, var);
    }

    return new String[] { reg, code.toString() };
  }

  /**
   * Change the owner of the register.
   * 
   * This will mark the register as used.
   * 
   * @param reg
   * @param value
   */
  public void changeOwn(String reg, LLVMValueRef value) {
    setInactive(registers.get(reg));
    Variable var = vars.get(getName(value));
    setActive(reg, var);
  }

  /**
   * Allocate new register for a value without loading it.
   * 
   * @param value
   * @return [0]: register [1]: asmcode
   */
  public String[] allocateFor(LLVMValueRef value) {
    expireRegisters();

    String code = "";
    String reg = findEmptyRegister();
    if (reg == null) {
      String[] res = spillRegister();
      reg = res[0];
      code = res[1];
    }

    Variable var = vars.get(getName(value));
    setActive(reg, var);

    return new String[] { reg, code };
  }

  /**
   * Get register in which the value is stored
   * 
   * @param value
   * @return
   */
  public String getRegister(LLVMValueRef value) {
    return vars.get(getName(value)).reg;
  }

  public void setLine(int line) {
    currentLine = line;
  }

  public int getStackOffset(LLVMValueRef value) {
    return vars.get(getName(value)).spOffset;
  }

}
