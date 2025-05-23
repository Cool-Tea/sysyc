import org.bytedeco.llvm.LLVM.*;

import static org.bytedeco.llvm.global.LLVM.*;

import java.util.*;

public class ConstPropagator extends Optimizer {
  static class Status {
    static class NotAConst extends Status {
    }

    static class Const extends Status {
      public int value;

      public Const(int value) {
        this.value = value;
      }
    }
  }

  static class Stmt {
    LLVMValueRef inst;
    HashMap<String, Status> in = new HashMap<>();
    HashMap<String, Status> out = new HashMap<>();
    HashSet<Stmt> pred = new HashSet<>();
    HashSet<Stmt> succ = new HashSet<>();

    public Stmt(LLVMValueRef inst) {
      this.inst = inst;
    }
  }

  private HashMap<String, Status> globlConstMap = new HashMap<>();
  private ArrayList<Stmt> stmts = new ArrayList<>();

  public ConstPropagator(LLVMModuleRef mod) {
    super(mod);
    collectGlobals();
  }

  private void collectGlobals() {
    for (LLVMValueRef globl = LLVMGetFirstGlobal(mod); globl != null; globl = LLVMGetNextGlobal(globl)) {
      LLVMValueRef init = LLVMGetInitializer(globl);
      long value = LLVMConstIntGetSExtValue(init);
      Status status = new Status.Const((int) value);
      globlConstMap.put(getName(globl), status);
    }
  }

  private void collectStmts(LLVMValueRef func) {
    stmts.clear();
    HashMap<LLVMBasicBlockRef, Integer> blockStartLines = new HashMap<>();
    int line = 0;
    for (LLVMBasicBlockRef block = LLVMGetFirstBasicBlock(func); block != null; block = LLVMGetNextBasicBlock(block)) {
      blockStartLines.put(block, line);
      for (LLVMValueRef inst = LLVMGetFirstInstruction(block); inst != null; inst = LLVMGetNextInstruction(inst)) {
        Stmt stmt = new Stmt(inst);
        stmts.add(stmt);
        line++;
      }
    }

    line = 0;
    for (LLVMBasicBlockRef block = LLVMGetFirstBasicBlock(func); block != null; block = LLVMGetNextBasicBlock(block)) {
      for (LLVMValueRef inst = LLVMGetFirstInstruction(block); inst != null; inst = LLVMGetNextInstruction(inst)) {
        Stmt stmt = stmts.get(line);
        int opcode = LLVMGetInstructionOpcode(inst);

        if (opcode == LLVMBr) {
          int opnum = LLVMGetNumOperands(inst);
          if (opnum == 1) {
            LLVMBasicBlockRef next = LLVMValueAsBasicBlock(LLVMGetOperand(inst, 0));
            Stmt succ = stmts.get(blockStartLines.get(next));
            stmt.succ.add(succ);
            succ.pred.add(stmt);
          } else {
            for (int i = 1; i <= 2; i++) {
              LLVMBasicBlockRef bb = LLVMValueAsBasicBlock(LLVMGetOperand(inst, i));
              Stmt succ = stmts.get(blockStartLines.get(bb));
              stmt.succ.add(succ);
              succ.pred.add(stmt);
            }
          }
        } else if (opcode == LLVMRet) {
        } else {
          Stmt succ = stmts.get(line + 1);
          stmt.succ.add(succ);
          succ.pred.add(stmt);
        }

        line++;
      }
    }
  }

  @Override
  public void optimize() {
    modified = false;
    for (LLVMValueRef func = LLVMGetFirstFunction(mod); func != null; func = LLVMGetNextFunction(func)) {
      collectStmts(func);
      propagate();
      replaceAll();
    }
  }

  private void propagate() {
    Stmt entry = stmts.get(0);
    entry.in.putAll(globlConstMap);
    Queue<Stmt> workList = new LinkedList<>();
    workList.add(entry);
    while (!workList.isEmpty()) {
      Stmt stmt = workList.poll();
      boolean changed = false;
      if (meet(stmt))
        changed = true;
      if (transfer(stmt))
        changed = true;
      if (changed) {
        workList.addAll(stmt.succ);
      }
    }
  }

  private void replaceAll() {
    for (Stmt stmt : stmts) {
      int opcode = LLVMGetInstructionOpcode(stmt.inst);
      switch (opcode) {
        case LLVMAlloca:
        case LLVMStore:
        case LLVMRet:
        case LLVMBr:
          continue;
        default:
          break;
      }

      String name = getName(stmt.inst);
      Status status = stmt.out.get(name);
      if (status != null && status instanceof Status.Const) {
        int value = ((Status.Const) status).value;
        LLVMValueRef constant = LLVMConstInt(LLVMTypeOf(stmt.inst), value, 1);
        LLVMReplaceAllUsesWith(stmt.inst, constant);
        LLVMInstructionEraseFromParent(stmt.inst);
        modified = true;
      }
    }
  }

  public static boolean hasResult(LLVMValueRef inst) {
    return !getName(inst).isEmpty();
  }

  private static boolean meet(Stmt stmt) {
    HashMap<String, Status> predStatus = new HashMap<>();

    for (Stmt pred : stmt.pred) {
      for (var entry : pred.out.entrySet()) {
        String name = entry.getKey();
        Status status = entry.getValue();
        if (!predStatus.containsKey(name)) {
          predStatus.put(name, status);
        } else {
          Status cS = predStatus.get(name);
          if (cS instanceof Status.NotAConst)
            continue;
          else if (status instanceof Status.NotAConst)
            predStatus.put(name, status);
          else {
            int lhs = ((Status.Const) status).value, rhs = ((Status.Const) cS).value;
            if (lhs != rhs) {
              predStatus.put(name, new Status.NotAConst());
            }
          }
        }
      }
    }

    boolean changed = false;
    for (var entry : predStatus.entrySet()) {
      String name = entry.getKey();
      Status status = entry.getValue();
      if (!stmt.in.containsKey(name)) {
        stmt.in.put(name, status);
        changed = true;
      } else {
        Status cS = stmt.in.get(name);
        if (cS instanceof Status.NotAConst)
          continue;
        if (status instanceof Status.NotAConst) {
          stmt.in.put(name, status);
          changed = true;
          continue;
        }
        int lhs = ((Status.Const) status).value, rhs = ((Status.Const) cS).value;
        if (lhs != rhs) {
          predStatus.put(name, status);
          changed = true;
        }
      }
    }

    return changed;
  }

  private static boolean isSameStatus(Status lhs, Status rhs) {
    if (lhs == null && rhs == null)
      return true;
    else if (lhs == null)
      return false;
    else if (rhs == null)
      return false;
    else if (lhs instanceof Status.NotAConst && rhs instanceof Status.NotAConst)
      return true;
    else if (lhs instanceof Status.Const && rhs instanceof Status.Const
        && ((Status.Const) lhs).value == ((Status.Const) rhs).value)
      return true;
    else
      return false;
  }

  private static boolean transferInToOut(Stmt stmt) {
    boolean changed = false;

    for (var entry : stmt.in.entrySet()) {
      String name = entry.getKey();
      Status status = entry.getValue();
      if (!isSameStatus(stmt.out.get(name), status))
        changed = true;
      stmt.out.put(name, status);
    }

    return changed;
  }

  private static boolean transfer(Stmt stmt) {
    boolean changed = transferInToOut(stmt);
    int opcode = LLVMGetInstructionOpcode(stmt.inst);
    switch (opcode) {
      case LLVMAlloca:
        return transferAlloca(stmt) || changed;
      case LLVMStore:
        return transferStore(stmt) || changed;
      case LLVMLoad:
        return transferLoad(stmt) || changed;
      case LLVMICmp:
        return transferICmp(stmt) || changed;
      case LLVMZExt:
        return transferZExt(stmt) || changed;
      case LLVMAdd:
      case LLVMSub:
      case LLVMMul:
      case LLVMSDiv:
      case LLVMSRem:
      case LLVMXor:
        return transferBinary(stmt) || changed;
      default:
        return changed;
    }
  }

  private static boolean transferAlloca(Stmt stmt) {
    LLVMValueRef target = stmt.inst;
    String tN = getName(target);

    if (!stmt.in.containsKey(tN)) {
      stmt.out.put(tN, null);
      return true;
    }

    return false;
  }

  private static boolean transferStore(Stmt stmt) {
    LLVMValueRef value = LLVMGetOperand(stmt.inst, 0);
    LLVMValueRef target = LLVMGetOperand(stmt.inst, 1);
    String tN = getName(target);
    Status tS = stmt.in.get(tN);
    Status vS = null;

    if (isConstant(value)) {
      long v = LLVMConstIntGetSExtValue(value);
      vS = new Status.Const((int) v);
    } else {
      vS = stmt.in.get(getName(value));
    }

    if (tS == null) {
      stmt.out.put(tN, vS);
      return true;
    }

    if (tS instanceof Status.NotAConst) {
      return false;
    }

    if (vS instanceof Status.NotAConst
        || ((Status.Const) tS).value != ((Status.Const) vS).value) {
      stmt.out.put(tN, vS);
      return true;
    }

    return false;
  }

  private static boolean transferLoad(Stmt stmt) {
    LLVMValueRef target = stmt.inst;
    LLVMValueRef value = LLVMGetOperand(stmt.inst, 0);
    String tN = getName(target);
    Status tS = stmt.in.get(tN);
    String vN = getName(value);
    Status vS = stmt.in.get(vN);

    if (tS == null) {
      stmt.out.put(tN, vS);
      return true;
    }

    if (tS instanceof Status.NotAConst) {
      return false;
    }

    if (vS instanceof Status.NotAConst
        || ((Status.Const) tS).value != ((Status.Const) vS).value) {
      stmt.out.put(tN, vS);
      return true;
    }

    return false;
  }

  private static boolean transferICmp(Stmt stmt) {
    LLVMValueRef target = stmt.inst;
    LLVMValueRef lhs = LLVMGetOperand(stmt.inst, 0);
    LLVMValueRef rhs = LLVMGetOperand(stmt.inst, 1);

    Status tS = stmt.in.get(getName(target));
    Status lS = null;
    Status rS = null;

    if (tS != null && tS instanceof Status.NotAConst) {
      return false;
    }

    if (isConstant(lhs)) {
      long v = LLVMConstIntGetSExtValue(lhs);
      lS = new Status.Const((int) v);
    } else {
      lS = stmt.in.get(getName(lhs));
    }

    if (isConstant(rhs)) {
      long v = LLVMConstIntGetSExtValue(rhs);
      rS = new Status.Const((int) v);
    } else {
      rS = stmt.in.get(getName(rhs));
    }

    if (lS instanceof Status.NotAConst || rS instanceof Status.NotAConst) {
      if (tS != null && tS instanceof Status.NotAConst) {
        return false;
      }
      stmt.out.put(getName(target), new Status.NotAConst());
      return true;
    }

    int opcode = LLVMGetICmpPredicate(stmt.inst);
    int value = 0, lv = ((Status.Const) lS).value, rv = ((Status.Const) rS).value;
    switch (opcode) {
      case LLVMIntEQ:
        value = lv == rv ? 1 : 0;
        break;
      case LLVMIntNE:
        value = lv != rv ? 1 : 0;
        break;
      case LLVMIntSGE:
        value = lv >= rv ? 1 : 0;
        break;
      case LLVMIntSGT:
        value = lv > rv ? 1 : 0;
        break;
      case LLVMIntSLE:
        value = lv <= rv ? 1 : 0;
        break;
      case LLVMIntSLT:
        value = lv < rv ? 1 : 0;
        break;
    }

    if (tS == null || ((Status.Const) tS).value != value) {
      stmt.out.put(getName(target), new Status.Const(value));
      return true;
    }

    return false;
  }

  private static boolean transferZExt(Stmt stmt) {
    LLVMValueRef target = stmt.inst;
    LLVMValueRef value = LLVMGetOperand(stmt.inst, 0);
    String tN = getName(target);
    Status tS = stmt.in.get(tN);
    String vN = getName(value);
    Status vS = stmt.in.get(vN);

    if (tS == null) {
      stmt.out.put(tN, vS);
      return true;
    }

    if (tS instanceof Status.NotAConst) {
      return false;
    }

    if (vS instanceof Status.NotAConst
        || ((Status.Const) tS).value != ((Status.Const) vS).value) {
      stmt.out.put(tN, vS);
      return true;
    }

    return false;
  }

  private static boolean transferBinary(Stmt stmt) {
    LLVMValueRef target = stmt.inst;
    LLVMValueRef lhs = LLVMGetOperand(stmt.inst, 0);
    LLVMValueRef rhs = LLVMGetOperand(stmt.inst, 1);

    Status tS = stmt.in.get(getName(target));
    Status lS = null;
    Status rS = null;

    if (tS != null && tS instanceof Status.NotAConst) {
      return false;
    }

    if (isConstant(lhs)) {
      long v = LLVMConstIntGetSExtValue(lhs);
      lS = new Status.Const((int) v);
    } else {
      lS = stmt.in.get(getName(lhs));
    }

    if (isConstant(rhs)) {
      long v = LLVMConstIntGetSExtValue(rhs);
      rS = new Status.Const((int) v);
    } else {
      rS = stmt.in.get(getName(rhs));
    }

    if (lS instanceof Status.NotAConst || rS instanceof Status.NotAConst) {
      if (tS != null && tS instanceof Status.NotAConst) {
        return false;
      }
      stmt.out.put(getName(target), new Status.NotAConst());
      return true;
    }

    int opcode = LLVMGetInstructionOpcode(stmt.inst);
    int value = 0, lv = ((Status.Const) lS).value, rv = ((Status.Const) rS).value;
    switch (opcode) {
      case LLVMAdd:
        value = lv + rv;
        break;
      case LLVMSub:
        value = lv - rv;
        break;
      case LLVMMul:
        value = lv * rv;
        break;
      case LLVMSDiv:
        value = lv / rv;
        break;
      case LLVMSRem:
        value = lv % rv;
        break;
      case LLVMXor:
        value = lv ^ rv;
        break;
    }

    if (tS == null || ((Status.Const) tS).value != value) {
      stmt.out.put(getName(target), new Status.Const(value));
      return true;
    }

    return false;
  }

  private static boolean isConstant(LLVMValueRef value) {
    return LLVMIsAConstantInt(value) != null;
  }

  private static String getName(LLVMValueRef value) {
    return LLVMGetValueName(value).getString();
  }

}