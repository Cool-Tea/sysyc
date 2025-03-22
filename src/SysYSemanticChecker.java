public class SysYSemanticChecker extends SysYParserBaseVisitor<Type> {
  private boolean hasError = false;
  private SysYScope curScope = null;
  private static final int UNDEF_VAR = 1, UNDEF_FUNC = 2, REDEF_VAR = 3,
      REDEF_FUNC = 4, NE_TYPE_ASSIGN = 5, MIS_OP = 6, MIS_RET = 7,
      MIS_PARAM = 8, UNINDEXABLE_VAR = 9,
      VAR_AS_FUNC = 10, ASSIGN_TO_FUNC = 11;

  private void printSemanticError(int errType, int line, String reason) {
    hasError = true;
    System.err.printf("Error type %d at Line %d: %s\n", errType, line, reason);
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
    if (curScope.currentHasSymbol(ctx.IDENT().getText())) {
      printSemanticError(REDEF_VAR, ctx.start.getLine(), "Redefined variable");
      return null;
    }

    Type type = new Type.IntType();
    for (var e : ctx.constExpr()) {
      type = new Type.ArrayType(type);
    }
    curScope.addSymbol(ctx.IDENT().getText(), type);

    if (ctx.constInitVal() != null) {
      Type valType = visit(ctx.constInitVal());
      if (type instanceof Type.IntType && valType instanceof Type.ArrayType) {
        printSemanticError(NE_TYPE_ASSIGN, ctx.start.getLine(), "Cannot assign array to int");
      } else if (valType instanceof Type.IntType && type instanceof Type.ArrayType) {
        printSemanticError(NE_TYPE_ASSIGN, ctx.start.getLine(), "Cannot assign int to array");
      }
    }

    return type;
  }

  @Override
  public Type visitVarDef(SysYParser.VarDefContext ctx) {
    if (curScope.currentHasSymbol(ctx.IDENT().getText())) {
      printSemanticError(REDEF_VAR, ctx.start.getLine(), "Redefined variable");
      return null;
    }

    Type type = new Type.IntType();
    for (var e : ctx.constExpr()) {
      type = new Type.ArrayType(type);
    }
    curScope.addSymbol(ctx.IDENT().getText(), type);

    if (ctx.initVal() != null) {
      Type valType = visit(ctx.initVal());
      if (type instanceof Type.IntType && valType instanceof Type.ArrayType) {
        printSemanticError(NE_TYPE_ASSIGN, ctx.start.getLine(), "Cannot assign array to int");
      } else if (valType instanceof Type.IntType && type instanceof Type.ArrayType) {
        printSemanticError(NE_TYPE_ASSIGN, ctx.start.getLine(), "Cannot assign int to array");
      }
    }

    return type;
  }

  @Override
  public Type visitFuncDef(SysYParser.FuncDefContext ctx) {
    if (curScope.hasSymbol(ctx.IDENT().getText())) {
      printSemanticError(REDEF_FUNC, ctx.start.getLine(), "Redefined function");
      return null;
    }

    Type retType = ctx.INT() != null ? new Type.IntType() : new Type.VoidType();
    Type.FuncType funcType = new Type.FuncType(retType);
    curScope.addSymbol(ctx.IDENT().getText(), funcType);

    SysYScope scope = curScope;
    curScope = new SysYScope(scope, ctx.IDENT().getText());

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
    if (curScope.currentHasSymbol(ctx.IDENT().getText())) {
      printSemanticError(REDEF_VAR, ctx.start.getLine(), "Redefined variable");
      return null;
    }

    Type type = new Type.IntType();
    for (var b : ctx.L_BRACKT()) {
      type = new Type.ArrayType(type);
    }

    curScope.addSymbol(ctx.IDENT().getText(), type);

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
        printSemanticError(UNDEF_FUNC, ctx.start.getLine(), "Undefined function");
        return null;
      }

      Type type = curScope.getSymbol(funcName);
      if (!(type instanceof Type.FuncType)) {
        printSemanticError(VAR_AS_FUNC, ctx.start.getLine(), "Use variable as function");
        return null;
      }

      Type.FuncType funcType = (Type.FuncType) type;

      if (ctx.funcArgs() != null) {
        var params = funcType.getParamTypes();
        var args = ctx.funcArgs().funcArg();
        if (params.size() != args.size()) {
          printSemanticError(MIS_PARAM, ctx.start.getLine(), "Mismatched param number");
        } else {
          for (int i = 0; i < params.size(); i++) {
            Type paramType = params.get(i);
            Type argType = visit(args.get(i));
            if (paramType.getClass() != argType.getClass()) {
              printSemanticError(MIS_PARAM, ctx.start.getLine(), "Mismatched param type");
            }
          }
        }
      }
      return funcType.getReturnType();
    } else if (ctx.PLUS() != null || ctx.MINUS() != null || ctx.NOT() != null) {
      return visit(ctx.expr(0));
    } else {
      Type lType = visit(ctx.expr(0));
      Type rType = visit(ctx.expr(1));
      if (!(lType instanceof Type.IntType) || !(rType instanceof Type.IntType)) {
        printSemanticError(MIS_OP, ctx.start.getLine(), "Unable to operate on non-int type");
      }
      return new Type.IntType();
    }
  }

  @Override
  public Type visitStmt(SysYParser.StmtContext ctx) {
    if (ctx.lval() != null) {
      Type lvalType = visit(ctx.lval());
      if (lvalType instanceof Type.FuncType) {
        printSemanticError(ASSIGN_TO_FUNC, ctx.start.getLine(), "Cannot assign to a function");
      }

      Type exprType = visit(ctx.expr());
      if (lvalType != null && lvalType.getClass() != exprType.getClass()) {
        printSemanticError(NE_TYPE_ASSIGN, ctx.start.getLine(), "Cannot assign array to int");
      }
    } else if (ctx.block() != null) {
      SysYScope scope = curScope;
      curScope = new SysYScope(scope, scope.getScopeName());
      visit(ctx.block());
      curScope = scope;
    } else if (ctx.IF() != null) {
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
      SysYScope scope = curScope;
      curScope = new SysYScope(scope, scope.getScopeName());
      visit(ctx.stmt(0));
      curScope = scope;
    } else if (ctx.BREAK() != null) {
    } else if (ctx.CONTINUE() != null) {
    } else if (ctx.RETURN() != null) {
      Type.FuncType funcType = (Type.FuncType) curScope.getSymbol(curScope.getScopeName());
      Type exprType = ctx.expr() != null ? visit(ctx.expr()) : new Type.VoidType();
      if (funcType.getReturnType().getClass() != exprType.getClass()) {
        printSemanticError(MIS_RET, ctx.start.getLine(), "Mismatched return type");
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
      printSemanticError(UNDEF_VAR, ctx.start.getLine(), "Undefined variable");
      return null;
    }

    Type type = curScope.getSymbol(ctx.IDENT().getText());
    if (type instanceof Type.IntType && !ctx.L_BRACKT().isEmpty()) {
      printSemanticError(UNINDEXABLE_VAR, ctx.start.getLine(), "Int is not indexable");
      return type;
    }

    for (var b : ctx.L_BRACKT()) {
      type = ((Type.ArrayType) type).getElemenType();
    }
    return type;
  }

}
