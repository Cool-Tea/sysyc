import java.util.ArrayList;
import java.util.HashMap;

import org.bytedeco.llvm.LLVM.*;
import static org.bytedeco.llvm.global.LLVM.*;

public class SysYRiscVAllocator {
  private static final String[] REG_NAMES = {
      "zero", "ra", "sp", "gp", "tp", "t0", "t1", "t2", "s0", "s1", "a0", "a1", "a2", "a3", "a4", "a5", "a6", "a7",
      "s2", "s3", "s4", "s5", "s6", "s7", "s8", "s9", "s10", "s11", "t3", "t4", "t5", "t6"
  };
  private static final Integer[] FREE_REG_IDS = {
      5, 6, 7, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31
  };

  private HashMap<Long, Variable> vars = new HashMap<>();
  private HashMap<Long, Integer> varRegs = new HashMap<>();
  private ArrayList<Variable> regs = new ArrayList<>(32);
  private int stackSize = 0;

  enum VariableType {
    GLOBAL, CONST, LOCAL, LABEL
  }

  static class Variable {
    public LLVMValueRef ref;
    public String name;
    public int start;
    public int end;
    public VariableType type;
    public Integer stackoff;

    public Variable(int line, LLVMValueRef ref) {
      this.ref = ref;
      this.name = LLVMGetValueName(ref).getString();
      this.start = this.end = line;
      this.stackoff = null;
      if (LLVMIsAGlobalVariable(ref) != null) {
        this.type = VariableType.GLOBAL;
      } else if (LLVMIsAConstant(ref) != null) {
        this.type = VariableType.CONST;
      } else if (LLVMIsABasicBlock(ref) != null) {
        this.type = VariableType.LABEL;
      } else {
        this.type = VariableType.LOCAL;
      }
    }

    public Long address() {
      return this.ref.address();
    }
  }

  private static int align16(int num) {
    return num % 16 == 0 ? num : (num / 16 + 1) * 16;
  }

  public SysYRiscVAllocator(LLVMValueRef func) {
    for (int i = 0; i < 32; i++)
      regs.add(null);

    int line = 0, localSize = 0;
    for (LLVMBasicBlockRef block = LLVMGetFirstBasicBlock(func); block != null; block = LLVMGetNextBasicBlock(block)) {
      for (LLVMValueRef inst = LLVMGetFirstInstruction(block); inst != null; inst = LLVMGetNextInstruction(inst)) {
        line++;
        if (!LLVMGetValueName(inst).getString().isEmpty()) {
          Variable var = new Variable(line, inst);
          vars.put(inst.address(), var);
          varRegs.put(inst.address(), null);
        }

        int opnum = LLVMGetNumOperands(inst);
        for (int i = 0; i < opnum; i++) {
          LLVMValueRef opr = LLVMGetOperand(inst, i);
          Variable var = vars.get(opr.address());
          if (var == null) {
            var = new Variable(line, opr);
            vars.put(opr.address(), var);
            varRegs.put(inst.address(), null);
          }
          var.end = line;
          if (var.type == VariableType.LOCAL) {
            localSize++;
          }
        }
      }
    }

    {
      int index = 0;
      for (Variable v : vars.values()) {
        if (v.type == VariableType.LOCAL) {
          v.stackoff = index * 4;
          index++;
        }
      }
    }

    stackSize = align16(localSize * 4);
  }

  public int getStackSize() {
    return stackSize;
  }

  /**
   * Get whether a local variable is active
   * 
   * @param variable must be local
   * @return
   */
  public boolean isActive(LLVMValueRef variable) {
    return varRegs.get(variable.address()) != null;
  }

  public String getVarRegister(LLVMValueRef variable) {
    Integer regid = varRegs.get(variable.address());
    if (regid == null)
      throw new RuntimeException("Variable is inactive.");
    return REG_NAMES[regid];
  }

  public Integer getVarStackOffset(LLVMValueRef variable) {
    Variable var = vars.get(variable.address());
    if (var.type != VariableType.LOCAL)
      throw new RuntimeException("Variable is not local.");
    return var.stackoff;
  }

  private Integer getFreeRegister() {
    for (Integer id : FREE_REG_IDS) {
      if (regs.get(id) == null)
        return id;
    }
    return null;
  }

  private void setInactive(Variable var) {
    if (!isActive(var.ref))
      return;
    regs.set(varRegs.get(var.address()), null);
    varRegs.put(var.address(), null);
  }

  private void setActive(Variable var, Integer regid) {
    regs.set(regid, var);
    varRegs.put(var.address(), regid);
  }

  private void expireRegisters(int line) {
    ArrayList<Variable> active = new ArrayList<>();
    for (Integer i : FREE_REG_IDS) {
      Variable var = regs.get(i);
      if (var == null)
        continue;
      active.add(var);
    }
    active.sort((lhs, rhs) -> {
      if (lhs.end == rhs.end)
        return lhs.start - rhs.start;
      else
        return lhs.end - rhs.end;
    });

    for (Variable v : active) {
      if (v.end >= line)
        return;
      setInactive(v);
    }
  }

  /**
   * Free one register
   * 
   * @return [0]: register index [1]: asm code
   */
  private Object[] spillRegister() {
    ArrayList<Variable> active = new ArrayList<>();
    for (Integer i : FREE_REG_IDS) {
      if (regs.get(i) != null)
        active.add(regs.get(i));
    }
    active.sort((lhs, rhs) -> {
      if (lhs.end == rhs.end)
        return lhs.start - rhs.start;
      else
        return lhs.end - rhs.end;
    });

    Object[] ret = new Object[2];

    int lastid = active.size() - 1;
    Variable spill = active.get(lastid);
    int regid = varRegs.get(spill.address());
    setInactive(spill);
    ret[0] = regid;
    if (spill.type == VariableType.LOCAL) {
      ret[1] = String.format("  sw %s, %d(s0)\n", REG_NAMES[regid], -spill.stackoff);
    } else if (spill.type == VariableType.GLOBAL) {
      ret[1] = String.format("  sw %s, %s, gp\n", REG_NAMES[regid], spill.name);
    } else {
      ret[1] = "";
    }

    return ret;
  }

  /**
   * Simply allocate register but not load.
   * 
   * @param ref A reference use to expire old register
   * @return
   */
  public String[] allocate(LLVMValueRef ref) {
    Variable var = vars.get(ref.address());

    if (var.type == VariableType.CONST) {
      return new String[] { "tp", "" };
    }

    if (var.type == VariableType.GLOBAL) {
      return new String[] { "ra", "" };
    }

    if (isActive(ref))
      return new String[] { getVarRegister(ref), "" };

    if (var.type == VariableType.LABEL)
      throw new RuntimeException("Cannot allocate for a label.");

    expireRegisters(var.start);
    Integer regid = getFreeRegister();
    StringBuilder code = new StringBuilder();
    if (regid == null) {
      Object[] res = spillRegister();
      regid = (int) res[0];
      code.append((String) res[1]);
    }

    setActive(var, regid);
    return new String[] { REG_NAMES[regid], code.toString() };
  }

  public String[] allocateLoad(LLVMValueRef ref) {
    Variable var = vars.get(ref.address());

    if (var.type == VariableType.CONST) {
      long value = LLVMConstIntGetSExtValue(var.ref);
      return new String[] { "tp", String.format("  li tp, %d\n", value) };
    }

    if (var.type == VariableType.GLOBAL) {
      return new String[] { "ra", String.format("  lw ra, %s\n", var.name) };
    }

    if (isActive(ref))
      return new String[] { getVarRegister(ref), "" };

    if (var.type == VariableType.LABEL)
      throw new RuntimeException("Cannot allocate for a label.");

    expireRegisters(var.start);
    Integer regid = getFreeRegister();
    StringBuilder code = new StringBuilder();
    if (regid == null) {
      Object[] res = spillRegister();
      regid = (int) res[0];
      code.append((String) res[1]);
    }

    setActive(var, regid);
    if (var.type == VariableType.LOCAL) {
      code.append(String.format("  lw %s, %d(s0)\n", REG_NAMES[regid], -var.stackoff));
    } else if (var.type == VariableType.GLOBAL) {
      code.append(String.format("  lw %s, %s\n", REG_NAMES[regid], var.name));
    }

    return new String[] { REG_NAMES[regid], code.toString() };
  }

  private Integer findRegid(String regname) {
    for (int i = 0; i < regs.size(); i++) {
      if (REG_NAMES[i].equals(regname))
        return i;
    }
    return null;
  }

  public void setOwn(String regname, LLVMValueRef value) {
    Integer regid = findRegid(regname);
    Variable curAcitve = regs.get(regid);
    setInactive(curAcitve);
    Variable toActive = vars.get(value.address());
    setActive(toActive, regid);
  }

}
