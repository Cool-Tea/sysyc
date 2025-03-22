public class SysYSemanticChecker extends SysYParserBaseVisitor<Type> {
  private boolean hasError = false;
  private SysYScope curScope = null;
  private static final int UNDEF_VAR = 1, UNDEF_FUNC = 2, REDEF_VAR = 3,
      REDEF_FUNC = 4, NE_TYPE_ASSIGN = 5, MIS_OP = 6, MIS_RET = 7,
      MIS_PARAM = 8, UNINDEXABLE_VAR = 9,
      VAR_AS_FUNC = 10, ASSIGN_TO_FUNC = 11;

  private void printSemanticError(int errType, int line, String reason) {
    hasError = true;
    System.err.printf("Error type %d at Line %d: %s.\n", errType, line, reason);
  }

  public boolean hasError() {
    return hasError;
  }

  @Override
  public Type visitProgram(SysYParser.ProgramContext ctx) {
    curScope = new SysYScope(null, "global");
    return super.visitProgram(ctx);
  }

  @Override
  public Type visitConstDef(SysYParser.ConstDefContext ctx) {
    String id = ctx.IDENT().getText();
    if (curScope.currentHasSymbol(id)) {
      printSemanticError(REDEF_VAR, ctx.start.getLine(),
          String.format("Redefined variable: %s", id));
      return null;
    }

    Type type = new Type.IntType();
    for (var cexpr : ctx.constExpr()) {
      visit(cexpr);
      type = new Type.ArrayType(type);
    }
    curScope.addSymbol(id, type);

    if (ctx.constInitVal() != null) {
      Type valType = visit(ctx.constInitVal());
      if (valType != null && type.getClass() != valType.getClass()) {
        printSemanticError(NE_TYPE_ASSIGN, ctx.start.getLine(), "type.Type mismatched for assignment");
      }
    }

    return type;
  }

  @Override
  public Type visitVarDef(SysYParser.VarDefContext ctx) {
    String id = ctx.IDENT().getText();
    if (curScope.currentHasSymbol(id)) {
      printSemanticError(REDEF_VAR, ctx.start.getLine(),
          String.format("Redefined variable: %s", id));
      return null;
    }

    Type type = new Type.IntType();
    for (var cexpr : ctx.constExpr()) {
      visit(cexpr);
      type = new Type.ArrayType(type);
    }
    curScope.addSymbol(id, type);

    if (ctx.initVal() != null) {
      Type valType = visit(ctx.initVal());
      if (valType != null && type.getClass() != valType.getClass()) {
        printSemanticError(NE_TYPE_ASSIGN, ctx.start.getLine(), "type.Type mismatched for assignment");
      }
    }

    return type;
  }

  @Override
  public Type visitFuncDef(SysYParser.FuncDefContext ctx) {
    String id = ctx.IDENT().getText();
    if (curScope.hasSymbol(id)) {
      printSemanticError(REDEF_FUNC, ctx.start.getLine(),
          String.format("Redefined function: %s", id));
      return null;
    }

    Type retType = ctx.INT() != null ? new Type.IntType() : new Type.VoidType();
    Type.FuncType funcType = new Type.FuncType(retType);
    curScope.addSymbol(id, funcType);

    SysYScope scope = curScope;
    curScope = new SysYScope(scope, id);

    if (ctx.funcParams() != null) {
      for (var param : ctx.funcParams().funcParam()) {
        Type paramType = visit(param);
        if (paramType != null)
          funcType.addParamType(paramType);
      }
    }

    visit(ctx.block());

    curScope = scope;

    return funcType;
  }

  @Override
  public Type visitFuncParam(SysYParser.FuncParamContext ctx) {
    String id = ctx.IDENT().getText();
    if (curScope.currentHasSymbol(id)) {
      printSemanticError(REDEF_VAR, ctx.start.getLine(),
          String.format("Redefined variable: %s", id));
      return null;
    }

    Type type = new Type.IntType();
    int numBrackt = ctx.L_BRACKT().size();
    for (int i = 0; i < numBrackt; i++) {
      if (i > 0)
        visit(ctx.expr(i - 1));
      type = new Type.ArrayType(type);
    }

    curScope.addSymbol(id, type);

    return type;
  }

  @Override
  public Type visitExpr(SysYParser.ExprContext ctx) {
    if (ctx.L_PAREN() != null && !ctx.expr().isEmpty()) {
      return visit(ctx.expr(0));
    } else if (ctx.lval() != null) {
      return visit(ctx.lval());
    } else if (ctx.number() != null) {
      return new Type.IntType();
    } else if (ctx.IDENT() != null) {
      String funcName = ctx.IDENT().getText();
      if (!curScope.hasSymbol(funcName)) {
        printSemanticError(UNDEF_FUNC, ctx.start.getLine(), String.format("Undefined function: %s", funcName));
        return null;
      }

      Type type = curScope.getSymbol(funcName);
      if (!(type instanceof Type.FuncType)) {
        printSemanticError(VAR_AS_FUNC, ctx.start.getLine(), String.format("Not a function: %s", funcName));
        return null;
      }

      Type.FuncType funcType = (Type.FuncType) type;
      var params = funcType.getParamTypes();

      if (ctx.funcArgs() == null) {
        if (!params.isEmpty())
          printSemanticError(MIS_PARAM, ctx.start.getLine(), "Function is not applicable for arguments");
      } else {
        // if (ctx.funcArgs() != null) {
        var args = ctx.funcArgs().funcArg();
        if (params.size() != args.size()) {
          printSemanticError(MIS_PARAM, ctx.start.getLine(), "Function is not applicable for arguments");
        } else {
          for (int i = 0; i < params.size(); i++) {
            Type paramType = params.get(i);
            Type argType = visit(args.get(i));
            if (argType != null && !paramType.isSameType(argType)) {
              printSemanticError(MIS_PARAM, ctx.start.getLine(), "Function is not applicable for arguments");
            }
          }
        }
      }
      return funcType.getReturnType();
    } else if (ctx.expr().size() == 1) {
      Type exprType = visit(ctx.expr(0));
      if (!(exprType instanceof Type.IntType)) {
        printSemanticError(MIS_OP, ctx.start.getLine(), "type.Type mismatched for operands");
      }
      return exprType;
    } else {
      Type lType = visit(ctx.expr(0));
      Type rType = visit(ctx.expr(1));
      if (!(lType instanceof Type.IntType) || !(rType instanceof Type.IntType)) {
        printSemanticError(MIS_OP, ctx.start.getLine(), "type.Type mismatched for operands");
        return null;
      }
      return lType;
    }
  }

  @Override
  public Type visitStmt(SysYParser.StmtContext ctx) {
    if (ctx.lval() != null) {
      Type lvalType = visit(ctx.lval());
      if (lvalType instanceof Type.FuncType) {
        printSemanticError(ASSIGN_TO_FUNC, ctx.start.getLine(),
            "The left-hand side of an assignment must be a variable");
      } else {
        Type exprType = visit(ctx.expr());
        if (lvalType != null && exprType != null && !lvalType.isSameType(exprType)) {
          printSemanticError(NE_TYPE_ASSIGN, ctx.start.getLine(), "type.Type mismatched for assignment");
        }
      }
    } else if (ctx.block() != null) {
      SysYScope scope = curScope;
      curScope = new SysYScope(scope, scope.getScopeName());
      visit(ctx.block());
      curScope = scope;
    } else if (ctx.IF() != null) {
      visit(ctx.cond());
      SysYScope scope = curScope;
      curScope = new SysYScope(scope, scope.getScopeName());
      visit(ctx.stmt(0));
      curScope = scope;

      if (ctx.ELSE() != null) {
        curScope = new SysYScope(scope, scope.getScopeName());
        visit(ctx.stmt(1));
        curScope = scope;
      }
    } else if (ctx.WHILE() != null) {
      visit(ctx.cond());
      SysYScope scope = curScope;
      curScope = new SysYScope(scope, scope.getScopeName());
      visit(ctx.stmt(0));
      curScope = scope;
    } else if (ctx.BREAK() != null) {
    } else if (ctx.CONTINUE() != null) {
    } else if (ctx.RETURN() != null) {
      Type.FuncType funcType = (Type.FuncType) curScope.getSymbol(curScope.getScopeName());
      Type exprType = ctx.expr() != null ? visit(ctx.expr()) : new Type.VoidType();
      if (exprType != null && !funcType.getReturnType().isSameType(exprType)) {
        printSemanticError(MIS_RET, ctx.start.getLine(), "type.Type mismatched for return");
      }
    } else {
      visit(ctx.expr());
    }

    return null;
  }

  @Override
  public Type visitLval(SysYParser.LvalContext ctx) {
    String id = ctx.IDENT().getText();
    if (!curScope.hasSymbol(id)) {
      printSemanticError(UNDEF_VAR, ctx.start.getLine(), String.format("Undefined variable: %s", id));
      return null;
    }

    Type type = curScope.getSymbol(id);
    StringBuilder sb = new StringBuilder("Not an array: ");
    sb.append(id);
    for (var expr : ctx.expr()) {
      visit(expr);
      if (!(type instanceof Type.ArrayType)) {
        printSemanticError(UNINDEXABLE_VAR, ctx.start.getLine(), sb.toString());
        return type;
      }
      sb.append("[]");
      type = ((Type.ArrayType) type).getElemenType();
    }
    return type;
  }

  @Override
  public Type visitConstInitVal(SysYParser.ConstInitValContext ctx) {
    if (ctx.constExpr() != null) {
      return visit(ctx.constExpr());
    }
    return new Type.ArrayType(new Type.IntType());
  }

  @Override
  public Type visitInitVal(SysYParser.InitValContext ctx) {
    if (ctx.expr() != null) {
      return visit(ctx.expr());
    }
    return new Type.ArrayType(new Type.IntType());
  }

  @Override
  public Type visitCond(SysYParser.CondContext ctx) {
    if (ctx.expr() != null)
      return visit(ctx.expr());
    Type lType = visit(ctx.cond(0));
    Type rType = visit(ctx.cond(1));
    if (!(lType instanceof Type.IntType) || !(rType instanceof Type.IntType)) {
      printSemanticError(MIS_OP, ctx.start.getLine(), "type.Type mismatched for operands");
      return null;
    }
    return lType;
  }

}
