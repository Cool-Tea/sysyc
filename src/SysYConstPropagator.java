import org.bytedeco.llvm.LLVM.*;

import static org.bytedeco.llvm.global.LLVM.*;

import java.util.*;

public class SysYConstPropagator extends SysYOptimizer {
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

  public SysYConstPropagator(LLVMModuleRef mod) {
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
            LLVMBasicBlockRef elze = LLVMValueAsBasicBlock(LLVMGetOperand(inst, 1));
            LLVMBasicBlockRef then = LLVMValueAsBasicBlock(LLVMGetOperand(inst, 2));
            Stmt succ = stmts.get(blockStartLines.get(then));
            stmt.succ.add(succ);
            succ.pred.add(stmt);
            succ = stmts.get(blockStartLines.get(elze));
            stmt.succ.add(succ);
            succ.pred.add(stmt);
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
      if (!stmt.pred.isEmpty())
        stmt.in.clear();
      for (Stmt pred : stmt.pred) {
        if (meet(stmt, pred))
          changed = true;
      }
      if (transfer(stmt))
        changed = true;
      if (changed) {
        workList.addAll(stmt.succ);
      }
    }
  }

  private void replaceAll() {
    for (Stmt stmt : stmts) {
      if (!hasResult(stmt.inst))
        continue;

      String name = getName(stmt.inst);
      Status status = stmt.out.get(name);
      if (status != null && status instanceof Status.Const) {
        int value = ((Status.Const) status).value;
        LLVMReplaceAllUsesWith(stmt.inst, LLVMConstInt(LLVMInt32Type(), value, 1));
        LLVMInstructionEraseFromParent(stmt.inst);
      }
    }
  }

  public static boolean hasResult(LLVMValueRef inst) {
    return !getName(inst).isEmpty();
  }

  private static boolean meet(Stmt stmt, Stmt pred) {
    boolean changed = false;

    for (var entry : pred.out.entrySet()) {
      String name = entry.getKey();
      Status status = entry.getValue();
      if (!stmt.in.containsKey(name)) {
        stmt.in.put(name, status);
        changed = true;
      } else {
        Status prevStatus = stmt.in.get(name);
        if (prevStatus instanceof Status.NotAConst || status instanceof Status.NotAConst) {
          continue;
        }
        Status.Const inS = (Status.Const) status;
        Status.Const prS = (Status.Const) prevStatus;
        if (inS.value != prS.value) {
          stmt.in.put(name, new Status.NotAConst());
          changed = true;
        }
      }
    }

    return changed;
  }

  private static boolean transfer(Stmt stmt) {
    stmt.out.clear();
    stmt.out.putAll(stmt.in);

    int opcode = LLVMGetInstructionOpcode(stmt.inst);
    switch (opcode) {
      case LLVMStore:
        return transferStore(stmt);
      case LLVMLoad:
        return transferLoad(stmt);
      case LLVMICmp:
        return transferICmp(stmt);
      case LLVMZExt:
        return transferZExt(stmt);
      case LLVMAdd:
      case LLVMSub:
      case LLVMMul:
      case LLVMSDiv:
      case LLVMSRem:
      case LLVMXor:
        return transferBinary(stmt);
      default:
        return true;
    }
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
      stmt.out.put(tN, new Status.NotAConst());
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
      stmt.out.put(tN, new Status.NotAConst());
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
      if (tS == null) {
        stmt.out.put(getName(target), new Status.NotAConst());
        return true;
      }
      return false;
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

    if (tS == null) {
      stmt.out.put(getName(target), new Status.Const(value));
      return true;
    }

    if (((Status.Const) tS).value != value) {
      stmt.out.put(getName(target), new Status.NotAConst());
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
      stmt.out.put(tN, new Status.NotAConst());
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
      if (tS == null) {
        stmt.out.put(getName(target), new Status.NotAConst());
        return true;
      }
      return false;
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

    if (tS == null) {
      stmt.out.put(getName(target), new Status.Const(value));
      return true;
    }

    if (((Status.Const) tS).value != value) {
      stmt.out.put(getName(target), new Status.NotAConst());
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