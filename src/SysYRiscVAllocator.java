import org.bytedeco.llvm.LLVM.*;
import static org.bytedeco.llvm.global.LLVM.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.Queue;
import java.util.TreeSet;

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
      "s6", "s7", "s8", "s9", "s10", "s11", "t3", "t4", "t5", "t6"
  };

  public static final String STACK_REG = "sp";

  public static final String CONST_REG = "t0";

  public static final String GLOBL_REG = "t1";

  public static final String TEMP_REG = "t2";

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
    public Integer stackId;
    public String reg;
    public Variable other;

    public Variable(String name, Segment lifetime) {
      this.name = name;
      this.lifetime = lifetime;
    }
  }

  private HashMap<String, Variable> vars = new HashMap<>();
  private HashMap<String, Variable> regs = new HashMap<>();
  private HashMap<String, Integer> varStates = new HashMap<>();
  private int currentLine = 0;
  private int stackSize = 0;

  public SysYRiscVAllocator() {
    for (String reg : ALL_REGS) {
      regs.put(reg, null);
    }
  }

  public void scanFunction(LLVMValueRef func) {
    vars.clear();

    // Collect lifetime
    var lifetimes = collectVariable(func);
    for (var entry : lifetimes.entrySet()) {
      vars.put(entry.getKey(), new Variable(entry.getKey(), entry.getValue()));
      varStates.put(entry.getKey(), 0);
    }

    // Allocate register
    allocateVariable();
    stackSize *= 4;
    if (stackSize % 16 != 0)
      stackSize = (stackSize / 16 + 1) * 16;
  }

  private static HashMap<String, Segment> collectVariable(LLVMValueRef func) {
    HashMap<String, Segment> ret = new HashMap<>();
    HashMap<LLVMBasicBlockRef, HashSet<String>> whilePatch = new HashMap<>();
    HashMap<LLVMBasicBlockRef, Integer> blockStart = new HashMap<>();

    int line = 0;
    for (LLVMBasicBlockRef block = LLVMGetFirstBasicBlock(func); block != null; block = LLVMGetNextBasicBlock(block)) {
      int blockStartLine = line;
      blockStart.put(block, blockStartLine);
      String blockName = LLVMGetBasicBlockName(block).getString();

      for (LLVMValueRef inst = LLVMGetFirstInstruction(block); inst != null; inst = LLVMGetNextInstruction(inst)) {
        line++;

        if (hasResult(inst)) {
          String name = getName(inst);
          Segment seg = new Segment(line, line);
          ret.put(name, seg);
        }

        int opnum = LLVMGetNumOperands(inst);
        for (int i = 0; i < opnum; i++) {
          LLVMValueRef opr = LLVMGetOperand(inst, i);
          if (isLocal(opr)) {
            Segment var = ret.get(getName(opr));
            var.end = line;

            if (var.begin < blockStartLine && blockName.startsWith("while.cond")) {
              HashSet<String> s = whilePatch.getOrDefault(block, new HashSet<>());
              s.add(getName(opr));
              whilePatch.put(block, s);
            }
          }
        }
      }
    }

    for (var entry : whilePatch.entrySet()) {
      LLVMBasicBlockRef block = entry.getKey();
      LLVMValueRef inst = LLVMGetLastInstruction(block);
      LLVMBasicBlockRef end = LLVMValueAsBasicBlock(LLVMGetOperand(inst, 1));
      var patchList = entry.getValue();
      int startLine = blockStart.get(end);
      for (String name : patchList) {
        Segment seg = ret.get(name);
        if (seg.end < startLine)
          seg.end = startLine;
      }
    }

    return ret;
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

    Queue<String> availReg = new LinkedList<>();
    for (String reg : VAR_REGS) {
      availReg.add(reg);
    }

    ArrayList<Variable> intervals = new ArrayList<>(vars.values());
    intervals.sort((lhs, rhs) -> {
      return lhs.lifetime.begin - rhs.lifetime.begin;
    });

    for (var interval : intervals) {
      expireOldIntervals(interval, active, availReg);
      interval.stackId = stackSize++;
      if (availReg.isEmpty()) {
        spillAtIntervals(interval, active);
      } else {
        String reg = availReg.poll();
        interval.reg = reg;
        active.add(interval);
      }
    }
  }

  private static void expireOldIntervals(Variable interval, TreeSet<Variable> active, Queue<String> availReg) {
    ArrayList<Variable> toBeRemoved = new ArrayList<>();
    ArrayList<Variable> toBeAdded = new ArrayList<>();
    for (var j : active) {
      if (j.lifetime.end >= interval.lifetime.begin)
        break;
      toBeRemoved.add(j);
      if (j.other != null && j.other.lifetime.end >= interval.lifetime.begin) {
        toBeAdded.add(j.other);
      } else {
        availReg.add(j.reg);
      }
    }
    for (var j : toBeRemoved) {
      active.remove(j);
    }
    for (var j : toBeAdded) {
      active.add(j);
    }
  }

  private void spillAtIntervals(Variable interval, TreeSet<Variable> active) {
    var spill = active.last();
    if (spill.lifetime.end > interval.lifetime.end) {
      interval.reg = spill.reg;
      interval.other = spill;
      active.remove(spill);
      active.add(interval);
    } else {
      interval.reg = TEMP_REG;
    }
  }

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
  public String[] allocate(LLVMValueRef value) {
    if (isConstant(value)) {
      long v = LLVMConstIntGetSExtValue(value);
      return new String[] { CONST_REG, opN("li", CONST_REG, String.valueOf(v)) };
    }

    String name = getName(value);
    if (isGlobal(value)) {
      return new String[] { GLOBL_REG, opN("lw", GLOBL_REG, name) };
    }

    Variable local = vars.get(name);
    Variable prev = regs.get(local.reg);
    StringBuilder code = new StringBuilder();
    if (prev != local) {
      if (prev != null && prev.lifetime.end > currentLine) {
        code.append(opN("sw", prev.reg, String.format("%d(sp)", getSpOffset(prev.stackId))));
        varStates.put(prev.name, 2);
      }
      if (local.reg.equals(TEMP_REG) || varStates.get(name) == 2) {
        code.append(opN("lw", local.reg, String.format("%d(sp)", getSpOffset(local.stackId))));
      }
      regs.put(local.reg, local);
      varStates.put(name, 1);
    }

    return new String[] { local.reg, code.toString() };
  }

  private int getSpOffset(int stackId) {
    return stackSize - stackId * 4;
  }

  public void setLine(int line) {
    currentLine = line;
  }
}
