import org.bytedeco.llvm.LLVM.*;
import static org.bytedeco.llvm.global.LLVM.*;

import java.util.*;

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
      "ra", "tp", "s0", "s1", "a0", "a1", "a2", "a3", "a4", "a5", "a6", "a7", "s2", "s3", "s4", "s5",
      "s6", "s7", "s8", "s9", "s10", "s11"
  };

  public static final String STACK_REG = "sp";

  public static final String CONST_REG = "t0";

  public static final String[] TEMP_REGS = { "t1", "t2", "t3", "t4", "t5", "t6" };

  static class Segment {
    public int begin;
    public int end;

    public Segment(int begin, int end) {
      this.begin = begin;
      this.end = end;
    }
  }

  static class Variable {
    public String name;
    public Segment lifetime;
    public String reg;

    public Variable(String name, Segment lifetime) {
      this.name = name;
      this.lifetime = lifetime;
    }
  }

  private HashMap<LLVMValueRef, Integer> instId;
  private ArrayList<LLVMValueRef> insts;
  private HashMap<String, Segment> blockRange;

  private HashMap<String, Variable> vars;
  private HashMap<String, Object> pinned;
  private int currentLine = 0;
  private int stackSize = 0;

  public SysYRiscVAllocator() {
  }

  public void scanFunction(LLVMValueRef func) {
    // Make instruction index
    makeInstIndex(func);

    // Collect informations
    collectInfos(func);

    // Allocate register
    allocateVariable();
    stackSize *= 4;
    if (stackSize % 16 != 0)
      stackSize = (stackSize / 16 + 1) * 16;
  }

  private void visitBB(LLVMBasicBlockRef block) {
    int start = currentLine;
    for (LLVMValueRef inst = LLVMGetFirstInstruction(block); inst != null; inst = LLVMGetNextInstruction(inst)) {
      instId.put(inst, currentLine);
      insts.add(inst);
      currentLine++;
    }
    int end = currentLine - 1;
    String blockName = getName(block);
    blockRange.put(blockName, new Segment(start, end));

    LLVMValueRef term = LLVMGetLastInstruction(block);
    int opcode = LLVMGetInstructionOpcode(term);
    if (opcode != LLVMRet) {
      int opnum = LLVMGetNumOperands(term);
      if (opnum == 1) {
        LLVMBasicBlockRef next = LLVMValueAsBasicBlock(LLVMGetOperand(term, 0));
        if (!blockRange.containsKey(getName(next)))
          visitBB(next);
      } else {
        LLVMBasicBlockRef elze = LLVMValueAsBasicBlock(LLVMGetOperand(term, 1));
        LLVMBasicBlockRef then = LLVMValueAsBasicBlock(LLVMGetOperand(term, 2));
        if (!blockRange.containsKey(getName(then)))
          visitBB(then);
        if (!blockRange.containsKey(getName(elze)))
          visitBB(elze);
      }
    }
  }

  private void makeInstIndex(LLVMValueRef func) {
    instId = new HashMap<>();
    insts = new ArrayList<>();
    blockRange = new HashMap<>();

    currentLine = 1;
    LLVMBasicBlockRef block = LLVMGetFirstBasicBlock(func);
    visitBB(block);
  }

  private void collectInfos(LLVMValueRef func) {
    vars = new HashMap<>();
    pinned = new HashMap<>();

    int currentVarReg = 0;

    currentLine = 1;
    for (LLVMValueRef inst : insts) {
      int opcode = LLVMGetInstructionOpcode(inst);
      if (hasResult(inst)) {
        String name = getName(inst);
        if (opcode == LLVMAlloca) {
          if (currentVarReg == VAR_REGS.length) {
            Integer stackId = stackSize++;
            pinned.put(name, stackId);
          } else {
            String reg = VAR_REGS[currentVarReg++];
            pinned.put(name, reg);
          }
        } else {
          Segment seg = new Segment(currentLine, currentLine);
          Variable var = new Variable(name, seg);
          vars.put(name, var);
        }
      }

      int opnum = LLVMGetNumOperands(inst);
      for (int i = 0; i < opnum; i++) {
        LLVMValueRef opr = LLVMGetOperand(inst, i);
        String name = getName(opr);
        if (vars.containsKey(name)) {
          Segment lifetime = vars.get(name).lifetime;
          lifetime.end = currentLine;
        }
      }

      currentLine++;
    }
  }

  private void allocateVariable() {
    TreeSet<Variable> active = new TreeSet<>(new Comparator<Variable>() {

      @Override
      public int compare(Variable lhs, Variable rhs) {
        if (lhs.lifetime.end == rhs.lifetime.end)
          return lhs.lifetime.begin - rhs.lifetime.begin;
        return lhs.lifetime.end - rhs.lifetime.end;
      }

    });

    TreeSet<String> availReg = new TreeSet<>();
    for (String reg : TEMP_REGS) {
      availReg.add(reg);
    }

    ArrayList<Variable> intervals = new ArrayList<>(vars.values());
    intervals.sort((lhs, rhs) -> {
      return lhs.lifetime.begin - rhs.lifetime.begin;
    });

    for (var interval : intervals) {
      expireOldIntervals(interval, active, availReg);
      if (availReg.isEmpty()) {
        throw new RuntimeException("Should not spill.");
      } else {
        String reg = availReg.first();
        availReg.remove(reg);
        interval.reg = reg;
        active.add(interval);
      }
    }
  }

  private static void expireOldIntervals(Variable interval, TreeSet<Variable> active, TreeSet<String> availReg) {
    ArrayList<Variable> toBeRemoved = new ArrayList<>();
    for (var j : active) {
      if (j.lifetime.end >= interval.lifetime.begin)
        break;
      toBeRemoved.add(j);
      availReg.add(j.reg);
    }
    for (var j : toBeRemoved) {
      active.remove(j);
    }
  }

  // private void spillAtIntervals(Variable interval, TreeSet<Variable> active) {
  // var spill = active.last();
  // if (spill.lifetime.end > interval.lifetime.end) {
  // interval.reg = spill.reg;
  // active.remove(spill);
  // active.add(interval);
  // } else {
  // interval.reg = null;
  // }
  // }

  public int getStackSize() {
    return stackSize;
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

  public static String getName(LLVMBasicBlockRef block) {
    return LLVMGetBasicBlockName(block).getString();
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

  /**
   * If value is a constant, use t0
   * If value is a global, use t1
   * If value is a local, use {@link #VAR_REGS}
   * 
   * If value is in register, use that register
   * 
   * @param value
   * @return
   */
  public String allocate(LLVMValueRef value) {
    if (isConstant(value)) {
      return CONST_REG;
    }

    String name = getName(value);
    return vars.get(name).reg;
  }

  public boolean isInRegister(LLVMValueRef value) {
    String name = getName(value);
    Object pos = pinned.get(name);
    return pos instanceof String;
  }

  public String getRegister(LLVMValueRef value) {
    String name = getName(value);
    Object pos = pinned.get(name);
    return (String) pos;
  }

  public Integer getSpOffset(LLVMValueRef value) {
    String name = getName(value);
    Object pos = pinned.get(name);
    Integer stackId = (Integer) pos;
    return getSpOffset(stackId);
  }

  public Segment getCurrentBlockRange() {
    LLVMValueRef inst = insts.get(currentLine - 1);
    LLVMBasicBlockRef block = LLVMGetInstructionParent(inst);
    return blockRange.get(getName(block));
  }

  public String getCurrentBlockName() {
    LLVMValueRef inst = insts.get(currentLine - 1);
    LLVMBasicBlockRef block = LLVMGetInstructionParent(inst);
    return getName(block);
  }

  private int getSpOffset(int stackId) {
    return stackSize - stackId * 4;
  }

  public void setCurrentInstruction(LLVMValueRef inst) {
    currentLine = instId.get(inst);
  }

  public int getCurrentLine() {
    return currentLine;
  }

  public ArrayList<LLVMValueRef> getInstructions() {
    return insts;
  }
}
