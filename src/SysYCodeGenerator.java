import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.PointerPointer;
import org.bytedeco.llvm.LLVM.*;

import static org.bytedeco.llvm.global.LLVM.*;

public class SysYCodeGenerator extends SysYParserBaseVisitor<LLVMValueRef> {
  private LLVMModuleRef mod = LLVMModuleCreateWithName("module");
  private LLVMBuilderRef builder = LLVMCreateBuilder();

  private ArrayList<HashMap<String, LLVMValueRef>> symtabStack = new ArrayList<>();

  static class WhileFrame {
    LLVMBasicBlockRef cond;
    LLVMBasicBlockRef body;
    LLVMBasicBlockRef end;

    public WhileFrame(LLVMBasicBlockRef c, LLVMBasicBlockRef b, LLVMBasicBlockRef e) {
      cond = c;
      body = b;
      end = e;
    }
  }

  private ArrayList<WhileFrame> whileStack = new ArrayList<>();

  private LLVMTypeRef i1Type = LLVMInt1Type();
  private LLVMTypeRef i32Type = LLVMInt32Type();
  private LLVMTypeRef voidType = LLVMVoidType();

  public SysYCodeGenerator() {
    symtabStack.add(new HashMap<>()); // global symtab
  }

  private HashMap<String, LLVMValueRef> getCurrentSymTab() {
    return symtabStack.get(symtabStack.size() - 1);
  }

  private boolean isInGlobalScope() {
    return symtabStack.size() == 1;
  }

  private void pushSymTab() {
    symtabStack.add(new HashMap<>());
  }

  private void popSymTab() {
    symtabStack.remove(symtabStack.size() - 1);
  }

  private boolean isPointer(LLVMValueRef value) {
    int type = LLVMGetValueKind(value);
    switch (type) {
      case LLVMGlobalVariableValueKind:
        return true;
      case LLVMInstructionValueKind: {
        if (LLVMGetInstructionOpcode(value) == LLVMAlloca)
          return true;
        else
          return false;
      }
      default:
        return false;
    }
  }

  private boolean isCurrentTerminated() {
    return LLVMGetBasicBlockTerminator(LLVMGetInsertBlock(builder)) != null;
  }

  private LLVMValueRef getSymbol(String name) {
    for (int i = symtabStack.size() - 1; i >= 0; i--) {
      var symtab = symtabStack.get(i);
      if (symtab.containsKey(name))
        return symtab.get(name);
    }
    return null;
  }

  public void printModule() {
    LLVMDumpModule(mod);
  }

  public LLVMModuleRef getModule() {
    return mod;
  }

  public void save(String path) {
    BytePointer err = new BytePointer();
    LLVMPrintModuleToFile(mod, path, err);
  }

  @Override
  public LLVMValueRef visitLval(SysYParser.LvalContext ctx) {
    String name = ctx.IDENT().getText();
    LLVMValueRef v = getSymbol(name);
    if (v == null) {
      throw new RuntimeException(String.format("Cannot find variable %s", ctx.IDENT()));
    }
    return v;
  }

  private static final boolean isHexadecimal(String number) {
    return number.startsWith("0x") || number.startsWith("0X");
  }

  private static final boolean isOctal(String number) {
    return number.startsWith("0") && number.length() > 1;
  }

  @Override
  public LLVMValueRef visitNumber(SysYParser.NumberContext ctx) {
    String value = ctx.getText();
    int v = 0;
    if (isHexadecimal(value)) {
      long lv = Long.valueOf(value.substring(2), 16);
      v = (int) lv;
    } else if (isOctal(value)) {
      long lv = Long.valueOf(value.substring(1), 8);
      v = (int) lv;
    } else {
      long lv = Long.valueOf(value);
      v = (int) lv;
    }
    return LLVMConstInt(i32Type, v, 0);
  }

  @Override
  public LLVMValueRef visitExpr(SysYParser.ExprContext ctx) {
    if (ctx.L_PAREN() != null && !ctx.expr().isEmpty()) {
      return visit(ctx.expr(0));
    } else if (ctx.lval() != null) {
      return visit(ctx.lval());
    } else if (ctx.number() != null) {
      return visit(ctx.number());
    } else if (ctx.IDENT() != null) {
      LLVMValueRef func = getSymbol(ctx.IDENT().getText());
      if (func == null) {
        throw new RuntimeException(String.format("Cannot find function %s", ctx.IDENT()));
      }
      LLVMTypeRef funcType = LLVMGetElementType(LLVMTypeOf(func));
      LLVMTypeRef retType = LLVMGetReturnType(funcType);

      int paramSize = LLVMCountParams(func);
      String retName = LLVMGetTypeKind(retType) == LLVMVoidTypeKind ? "" : "calltmp";

      if (ctx.funcArgs() == null) {
        if (paramSize > 0) {
          throw new RuntimeException("Mismatched param type");
        } else {
          return LLVMBuildCall2(builder, funcType, func, null, 0, retName);
        }
      }

      var funcArgs = ctx.funcArgs().funcArg();
      if (paramSize != funcArgs.size()) {
        throw new RuntimeException("Mismatched param type");
      }

      PointerPointer<LLVMValueRef> args = new PointerPointer<>(paramSize);
      for (int i = 0; i < paramSize; i++) {
        var funcArg = funcArgs.get(i);
        LLVMValueRef arg = visit(funcArg);
        if (isPointer(arg)) {
          arg = LLVMBuildLoad2(builder, i32Type, arg, "argtmp");
        }
        args.put(i, arg);
      }

      return LLVMBuildCall2(builder, funcType, func, args, paramSize, retName);
    } else if (ctx.expr().size() == 1) {
      LLVMValueRef v = visit(ctx.expr(0));
      if (isPointer(v)) {
        v = LLVMBuildLoad2(builder, i32Type, v, "tmp");
      }
      if (ctx.PLUS() != null) {
        return v;
      } else if (ctx.MINUS() != null) {
        return LLVMBuildNeg(builder, v, "negtmp");
      } else if (ctx.NOT() != null) {
        LLVMValueRef cmp = LLVMBuildICmp(builder, LLVMIntNE, v, LLVMConstInt(i32Type, 0, 0), "tmp");
        cmp = LLVMBuildXor(builder, cmp, LLVMConstInt(i1Type, 1, 0), "tmp");
        return LLVMBuildZExt(builder, cmp, i32Type, "lnottmp");
      }
    } else {
      LLVMValueRef lhs = visit(ctx.expr(0));
      if (isPointer(lhs)) {
        lhs = LLVMBuildLoad2(builder, i32Type, lhs, "tmp");
      }
      LLVMValueRef rhs = visit(ctx.expr(1));
      if (isPointer(rhs)) {
        rhs = LLVMBuildLoad2(builder, i32Type, rhs, "tmp");
      }

      if (ctx.MUL() != null) {
        return LLVMBuildMul(builder, lhs, rhs, "multmp");
      } else if (ctx.DIV() != null) {
        return LLVMBuildSDiv(builder, lhs, rhs, "divtmp");
      } else if (ctx.MOD() != null) {
        return LLVMBuildSRem(builder, lhs, rhs, "modtmp");
      } else if (ctx.PLUS() != null) {
        return LLVMBuildAdd(builder, lhs, rhs, "addtmp");
      } else if (ctx.MINUS() != null) {
        return LLVMBuildSub(builder, lhs, rhs, "subtmp");
      }
    }
    throw new RuntimeException("Should not reach here!");
  }

  @Override
  public LLVMValueRef visitFuncDef(SysYParser.FuncDefContext ctx) {
    LLVMTypeRef retType = ctx.VOID() != null ? voidType : i32Type;
    int paramSize = 0;
    List<SysYParser.FuncParamContext> funcParams = null;
    PointerPointer<LLVMTypeRef> paramTypes = null;
    if (ctx.funcParams() != null) {
      funcParams = ctx.funcParams().funcParam();
      paramSize = funcParams.size();
      paramTypes = new PointerPointer<>(paramSize);
    }

    for (int i = 0; i < paramSize; i++) {
      // TODO: support array
      paramTypes.put(i, i32Type);
    }

    String funcName = ctx.IDENT().getText();
    LLVMTypeRef funcType = LLVMFunctionType(retType, paramTypes, paramSize, 0);
    LLVMValueRef func = LLVMAddFunction(mod, funcName, funcType);
    getCurrentSymTab().put(funcName, func);
    pushSymTab();

    LLVMBasicBlockRef entry = LLVMAppendBasicBlock(func, funcName + "Entry");
    LLVMPositionBuilderAtEnd(builder, entry);
    var symtab = getCurrentSymTab();
    for (int i = 0; i < paramSize; i++) {
      LLVMValueRef param = LLVMGetParam(func, i);
      var funcParam = funcParams.get(i);
      String name = funcParam.IDENT().getText();
      LLVMValueRef local = LLVMBuildAlloca(builder, i32Type, name);
      LLVMBuildStore(builder, param, local);
      symtab.put(name, local);
    }

    visit(ctx.block());
    if (!isCurrentTerminated()) {
      if (ctx.VOID() != null) {
        LLVMBuildRetVoid(builder);
      } else {
        LLVMBuildRet(builder, LLVMConstInt(i32Type, 0, 0));
      }
    }

    LLVMVerifyFunction(func, 0);

    popSymTab();
    return func;
  }

  @Override
  public LLVMValueRef visitConstDef(SysYParser.ConstDefContext ctx) {
    // TODO: support array
    LLVMValueRef variable = null;
    LLVMValueRef initV = visit(ctx.constInitVal());
    if (isPointer(initV)) {
      initV = LLVMBuildLoad2(builder, i32Type, initV, "tmp");
    }
    if (isInGlobalScope()) {
      variable = LLVMAddGlobal(mod, i32Type, ctx.IDENT().getText());
      LLVMSetInitializer(variable, initV);
    } else {
      variable = LLVMBuildAlloca(builder, i32Type, ctx.IDENT().getText());
      LLVMBuildStore(builder, initV, variable);
    }
    getCurrentSymTab().put(ctx.IDENT().getText(), variable);
    return variable;
  }

  @Override
  public LLVMValueRef visitVarDef(SysYParser.VarDefContext ctx) {
    // TODO: support array
    LLVMValueRef variable = null;
    if (isInGlobalScope()) {
      variable = LLVMAddGlobal(mod, i32Type, ctx.IDENT().getText());
      if (ctx.initVal() != null) {
        LLVMValueRef initV = visit(ctx.initVal());
        if (isPointer(initV)) {
          initV = LLVMBuildLoad2(builder, i32Type, initV, "tmp");
        }
        LLVMSetInitializer(variable, initV);
      } else {
        LLVMSetInitializer(variable, LLVMConstInt(i32Type, 0, 0));
      }
    } else {
      variable = LLVMBuildAlloca(builder, i32Type, ctx.IDENT().getText());
      if (ctx.initVal() != null) {
        LLVMValueRef initV = visit(ctx.initVal());
        if (isPointer(initV)) {
          initV = LLVMBuildLoad2(builder, i32Type, initV, "tmp");
        }
        LLVMBuildStore(builder, initV, variable);
      } else {
        LLVMBuildStore(builder, LLVMConstInt(i32Type, 0, 0), variable);
      }
    }
    getCurrentSymTab().put(ctx.IDENT().getText(), variable);
    return variable;
  }

  @Override
  public LLVMValueRef visitStmt(SysYParser.StmtContext ctx) {
    if (ctx.lval() != null) {
      String name = ctx.lval().IDENT().getText();
      LLVMValueRef lval = getSymbol(name);
      if (lval == null) {
        throw new RuntimeException(String.format("Cannot fint variable %s", name));
      }
      LLVMValueRef value = visit(ctx.expr());
      if (isPointer(value)) {
        value = LLVMBuildLoad2(builder, i32Type, value, "tmp");
      }
      LLVMBuildStore(builder, value, lval);
      return null;
    } else if (ctx.block() != null) {
      pushSymTab();
      visit(ctx.block());
      popSymTab();
      return null;
    } else if (ctx.IF() != null) {
      LLVMValueRef func = LLVMGetBasicBlockParent(LLVMGetInsertBlock(builder));

      LLVMBasicBlockRef thenBr = LLVMAppendBasicBlock(func, "if.then");
      LLVMBasicBlockRef elseBr = LLVMAppendBasicBlock(func, "if.else");
      LLVMBasicBlockRef end = ctx.ELSE() != null ? LLVMAppendBasicBlock(func, "if.end") : elseBr;

      LLVMValueRef res = visit(ctx.cond());
      LLVMValueRef cmp = LLVMBuildICmp(builder, LLVMIntNE, res, LLVMConstInt(i32Type, 0, 0), "iftmp");
      LLVMBuildCondBr(builder, cmp, thenBr, elseBr);

      LLVMPositionBuilderAtEnd(builder, thenBr);
      visit(ctx.stmt(0));
      if (!isCurrentTerminated()) {
        LLVMBuildBr(builder, end);
      }
      // thenBr = LLVMGetInsertBlock(builder);

      if (ctx.ELSE() != null) {
        LLVMPositionBuilderAtEnd(builder, elseBr);
        visit(ctx.stmt(1));
        if (!isCurrentTerminated()) {
          LLVMBuildBr(builder, end);
        }
        // elseBr = LLVMGetInsertBlock(builder);
      }

      LLVMPositionBuilderAtEnd(builder, end);
      return null;
    } else if (ctx.WHILE() != null) {
      LLVMValueRef func = LLVMGetBasicBlockParent(LLVMGetInsertBlock(builder));

      LLVMBasicBlockRef cond = LLVMAppendBasicBlock(func, "while.cond");
      LLVMBasicBlockRef body = LLVMAppendBasicBlock(func, "while.body");
      LLVMBasicBlockRef end = LLVMAppendBasicBlock(func, "while.end");

      whileStack.add(new WhileFrame(cond, body, end));
      LLVMBuildBr(builder, cond);

      LLVMPositionBuilderAtEnd(builder, cond);
      LLVMValueRef res = visit(ctx.cond());
      LLVMValueRef cmp = LLVMBuildICmp(builder, LLVMIntNE, res, LLVMConstInt(i32Type, 0, 0), "whiletmp");
      LLVMBuildCondBr(builder, cmp, body, end);

      LLVMPositionBuilderAtEnd(builder, body);
      visit(ctx.stmt(0));
      if (!isCurrentTerminated()) {
        LLVMBuildBr(builder, cond);
      }
      // body = LLVMGetInsertBlock(builder);

      LLVMPositionBuilderAtEnd(builder, end);
      whileStack.remove(whileStack.size() - 1);
      return null;
    } else if (ctx.BREAK() != null) {
      LLVMValueRef func = LLVMGetBasicBlockParent(LLVMGetInsertBlock(builder));
      LLVMBasicBlockRef after = LLVMAppendBasicBlock(func, "break.after");

      WhileFrame frame = whileStack.get(whileStack.size() - 1);
      LLVMBuildBr(builder, frame.end);

      LLVMPositionBuilderAtEnd(builder, after);
      return null;
    } else if (ctx.CONTINUE() != null) {
      LLVMValueRef func = LLVMGetBasicBlockParent(LLVMGetInsertBlock(builder));
      LLVMBasicBlockRef after = LLVMAppendBasicBlock(func, "continue.after");

      WhileFrame frame = whileStack.get(whileStack.size() - 1);
      LLVMBuildBr(builder, frame.cond);

      LLVMPositionBuilderAtEnd(builder, after);
      return null;
    } else if (ctx.RETURN() != null) {
      if (ctx.expr() != null) {
        LLVMValueRef retV = visit(ctx.expr());
        if (isPointer(retV)) {
          retV = LLVMBuildLoad2(builder, i32Type, retV, "rettmp");
        }
        LLVMBuildRet(builder, retV);
        return null;
      } else {
        LLVMBuildRetVoid(builder);
        return null;
      }
    } else {
      if (ctx.expr() != null) {
        visit(ctx.expr());
      }
      return null;
    }
  }

  @Override
  public LLVMValueRef visitCond(SysYParser.CondContext ctx) {
    if (ctx.expr() != null) {
      LLVMValueRef v = visit(ctx.expr());
      if (isPointer(v)) {
        v = LLVMBuildLoad2(builder, i32Type, v, "tmp");
      }
      return v;
    }

    LLVMValueRef func = LLVMGetBasicBlockParent(LLVMGetInsertBlock(builder));

    if (ctx.OR() != null) {
      LLVMBasicBlockRef lhsB = LLVMGetInsertBlock(builder);
      LLVMBasicBlockRef rhsB = LLVMAppendBasicBlock(func, "or.false");
      LLVMBasicBlockRef merge = LLVMAppendBasicBlock(func, "or.merge");

      LLVMValueRef lhs = visit(ctx.cond(0));
      LLVMValueRef cmp = LLVMBuildICmp(builder, LLVMIntNE, lhs, LLVMConstInt(i32Type, 0, 0), "tmp");
      LLVMBuildCondBr(builder, cmp, merge, rhsB);
      lhsB = LLVMGetInsertBlock(builder);

      LLVMPositionBuilderAtEnd(builder, rhsB);
      LLVMValueRef rhs = visit(ctx.cond(1));
      LLVMBuildBr(builder, merge);
      rhsB = LLVMGetInsertBlock(builder);

      LLVMPositionBuilderAtEnd(builder, merge);
      LLVMValueRef phi = LLVMBuildPhi(builder, i32Type, "ortmp");
      PointerPointer<LLVMValueRef> phiVs = new PointerPointer<>(2);
      phiVs.put(0, lhs);
      phiVs.put(1, rhs);
      PointerPointer<LLVMBasicBlockRef> phiBs = new PointerPointer<>(2);
      phiBs.put(0, lhsB);
      phiBs.put(1, rhsB);
      LLVMAddIncoming(phi, phiVs, phiBs, 2);

      return phi;
    }

    if (ctx.AND() != null) {
      LLVMBasicBlockRef lhsB = LLVMGetInsertBlock(builder);
      LLVMBasicBlockRef rhsB = LLVMAppendBasicBlock(func, "and.true");
      LLVMBasicBlockRef merge = LLVMAppendBasicBlock(func, "and.merge");

      LLVMValueRef lhs = visit(ctx.cond(0));
      LLVMValueRef cmp = LLVMBuildICmp(builder, LLVMIntNE, lhs, LLVMConstInt(i32Type, 0, 0), "tmp");
      LLVMBuildCondBr(builder, cmp, rhsB, merge);
      lhsB = LLVMGetInsertBlock(builder);

      LLVMPositionBuilderAtEnd(builder, rhsB);
      LLVMValueRef rhs = visit(ctx.cond(1));
      LLVMBuildBr(builder, merge);
      rhsB = LLVMGetInsertBlock(builder);

      LLVMPositionBuilderAtEnd(builder, merge);
      LLVMValueRef phi = LLVMBuildPhi(builder, i32Type, "andtmp");
      PointerPointer<LLVMValueRef> phiVs = new PointerPointer<>(2);
      phiVs.put(0, lhs);
      phiVs.put(1, rhs);
      PointerPointer<LLVMBasicBlockRef> phiBs = new PointerPointer<>(2);
      phiBs.put(0, lhsB);
      phiBs.put(1, rhsB);
      LLVMAddIncoming(phi, phiVs, phiBs, 2);

      return phi;
    }

    LLVMValueRef lhs = visit(ctx.cond(0));
    LLVMValueRef rhs = visit(ctx.cond(1));
    LLVMValueRef res = null;

    if (ctx.LT() != null) {
      res = LLVMBuildICmp(builder, LLVMIntSLT, lhs, rhs, "lttmp");
    } else if (ctx.GT() != null) {
      res = LLVMBuildICmp(builder, LLVMIntSGT, lhs, rhs, "gttmp");
    } else if (ctx.LE() != null) {
      res = LLVMBuildICmp(builder, LLVMIntSLE, lhs, rhs, "letmp");
    } else if (ctx.GE() != null) {
      res = LLVMBuildICmp(builder, LLVMIntSGE, lhs, rhs, "getmp");
    } else if (ctx.EQ() != null) {
      res = LLVMBuildICmp(builder, LLVMIntEQ, lhs, rhs, "eqtmp");
    } else if (ctx.NEQ() != null) {
      res = LLVMBuildICmp(builder, LLVMIntNE, lhs, rhs, "netmp");
    } else if (ctx.AND() != null) {
      res = LLVMBuildAnd(builder, lhs, rhs, "andtmp");
    } else if (ctx.OR() != null) {
      res = LLVMBuildOr(builder, lhs, rhs, "ortmp");
    } else {
      throw new RuntimeException("Should not reach here!");
    }
    res = LLVMBuildZExt(builder, res, i32Type, "condtmp");
    return res;
  }
}
