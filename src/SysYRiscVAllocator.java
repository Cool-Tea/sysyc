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
      5, 6, 7, 10, 11, 12, 13, 14, 15, 16, 17, 28, 29, 30, 31
  };

  private LLVMValueRef func;
  private HashMap<String, Variable> vars = new HashMap<>();
  private ArrayList<Variable> regs = new ArrayList<>(32);
  private int stackSize = 0;

  static class Variable {
    public String name;
    public int start;
    public int end;
    public int regid; // for allocate
    public int stackoff; // for allocate
    public boolean isTemp;
    public boolean firstAlloca;

    public Variable(int line, String name, boolean isTemp) {
      this.start = this.end = line;
      this.name = name;
      this.isTemp = isTemp;
      this.regid = -1;
      this.stackoff = -1;
      this.firstAlloca = true;
    }
  }

  public SysYRiscVAllocator(LLVMValueRef func) {
    this.func = func;
    scanVarLifetime();
    stackSize = align16(vars.size() * 4);
    setVarStack();
  }

  public int getStackSize() {
    return stackSize;
  }

  public boolean isActive(LLVMValueRef variable) {
    String name = LLVMGetValueName(variable).getString();
    return vars.get(name).regid >= 0;
  }

  public String getVarRegister(LLVMValueRef variable) {
    String name = LLVMGetValueName(variable).getString();
    Variable seg = vars.get(name);
    if (seg.regid < 0)
      return null;
    else
      return REG_NAMES[seg.regid];
  }

  private boolean isExhausted() {
    for (Integer id : FREE_REG_IDS) {
      if (regs.get(id) == null)
        return false;
    }
    return true;
  }

  private int getFreeRegister() {
    for (Integer id : FREE_REG_IDS) {
      if (regs.get(id) == null)
        return id;
    }
    return -1;
  }

  private void expireRegisters(Variable variable) {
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

    for (Variable v : active) {
      if (v.end > variable.start)
        return;
      regs.set(v.regid, null);
      v.regid = -1;
    }
  }

  /**
   * Replace some register with newer value
   * 
   * @param variable
   * @return asm code
   */
  private String spillRegister(Variable variable) {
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

    StringBuilder sb = new StringBuilder();

    int lastid = active.size() - 1;
    Variable spill = active.get(lastid);
    int regid = spill.regid;
    spill.regid = -1;
    sb.append(String.format("  sw %s, %d(s0)\n", REG_NAMES[regid], -spill.stackoff));

    variable.regid = regid;
    regs.set(regid, variable);
    if (variable.firstAlloca) {
      variable.firstAlloca = false;
    } else {
      sb.append(String.format("  lw %s, %d(s0)\n", REG_NAMES[regid], -variable.stackoff));
    }

    return sb.toString();
  }

  /**
   * Generate lw && sw for variable.
   * 
   * @param variable must be local and inactive
   * @return asm code
   */
  public String allocate(LLVMValueRef variable) {
    Variable var = vars.get(LLVMGetValueName(variable).getString());

    expireRegisters(var);
    if (isExhausted()) {
      return spillRegister(var);
    } else {
      int regid = getFreeRegister();
      var.regid = regid;
      regs.set(regid, var);
      if (var.firstAlloca) {
        var.firstAlloca = false;
        return "";
      } else {
        return String.format("  lw %s, %d(s0)\n", REG_NAMES[regid], -var.stackoff);
      }
    }
  }

  private static int align16(int num) {
    return num % 16 == 0 ? num : (num / 16 + 1) * 16;
  }

  private void setVarStack() {
    int i = 0;
    for (Variable v : vars.values()) {
      v.stackoff = i * 4;
      i++;
    }
  }

  private void scanVarLifetime() {
    int line = 0;
    for (LLVMBasicBlockRef block = LLVMGetFirstBasicBlock(func); block != null; block = LLVMGetNextBasicBlock(block)) {
      for (LLVMValueRef inst = LLVMGetFirstInstruction(block); inst != null; inst = LLVMGetNextInstruction(inst)) {
        line++;
        if (!LLVMGetValueName(inst).getString().isEmpty()) {
          boolean isAlloca = LLVMGetInstructionOpcode(inst) == LLVMAlloca;
          Variable seg = new Variable(line, LLVMGetValueName(inst).getString(), isAlloca);
          vars.put(seg.name, seg);
        }

        int opnum = LLVMGetNumOperands(inst);
        for (int i = 0; i < opnum; i++) {
          LLVMValueRef opr = LLVMGetOperand(inst, i);
          if (LLVMIsAGlobalVariable(opr) == null && LLVMIsAConstant(opr) == null) {
            String name = LLVMGetValueName(opr).getString();
            Variable seg = vars.get(name);
            seg.end = line;
          }
        }
      }
    }
  }

}
