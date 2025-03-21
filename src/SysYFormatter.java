public class SysYFormatter extends SysYParserBaseVisitor<String> {
  private static final String INDENT_STRING = " ".repeat(4);
  private int indent = 0;
  private int unitCount = 0;

  private String getIndentString() {
    return INDENT_STRING.repeat(indent);
  }

  @Override
  public String visitCompUnit(SysYParser.CompUnitContext ctx) {
    StringBuilder sb = new StringBuilder();
    for (var child : ctx.children) {
      unitCount++;
      sb.append(super.visit(child)).append('\n');
    }
    return sb.toString();
  }

  @Override
  public String visitFuncDef(SysYParser.FuncDefContext ctx) {
    String returnType = ctx.getChild(0).getText();
    String funcParams = ctx.funcParams() == null ? "" : super.visit(ctx.funcParams());
    String block = super.visit(ctx.block());

    StringBuilder sb = new StringBuilder();

    if (unitCount > 1) {
      sb.append('\n');
    }

    sb.append(returnType).append(' ')
        .append(ctx.IDENT())
        .append(ctx.L_PAREN()).append(funcParams).append(ctx.R_PAREN()).append(' ')
        .append(block);

    return sb.toString();
  }

  @Override
  public String visitFuncParam(SysYParser.FuncParamContext ctx) {
    String brackets = "";
    if (ctx.getChildCount() > 2) {
      StringBuilder sb = new StringBuilder();
      sb.append("[]");
      for (var expr : ctx.expr()) {
        sb.append('[')
            .append(super.visit(expr))
            .append(']');
      }
      brackets = sb.toString();
    }

    StringBuilder sb = new StringBuilder();
    sb.append(ctx.INT()).append(' ')
        .append(ctx.IDENT())
        .append(brackets);

    return sb.toString();
  }

  @Override
  public String visitFuncParams(SysYParser.FuncParamsContext ctx) {
    var params = ctx.funcParam();

    StringBuilder sb = new StringBuilder();
    sb.append(super.visit(params.get(0)));

    for (int i = 1; i < params.size(); i++) {
      sb.append(", ")
          .append(super.visit(params.get(i)));
    }

    return sb.toString();
  }

  @Override
  public String visitBlock(SysYParser.BlockContext ctx) {
    StringBuilder sb = new StringBuilder();
    sb.append(ctx.L_BRACE()).append('\n');
    indent++;
    for (var item : ctx.blockItem()) {
      sb.append(getIndentString()).append(super.visit(item)).append('\n');
    }
    indent--;
    sb.append(getIndentString()).append(ctx.R_BRACE());

    return sb.toString();
  }

  @Override
  public String visitBlockItem(SysYParser.BlockItemContext ctx) {
    return super.visit(ctx.getChild(0));
  }

  @Override
  public String visitCond(SysYParser.CondContext ctx) {
    if (ctx.expr() != null) {
      return super.visit(ctx.expr());
    }
    StringBuilder sb = new StringBuilder();
    sb.append(super.visit(ctx.cond(0))).append(' ')
        .append(ctx.getChild(1)).append(' ')
        .append(super.visit(ctx.cond(1)));
    return sb.toString();
  }

  @Override
  public String visitConstDecl(SysYParser.ConstDeclContext ctx) {
    var cdefs = ctx.constDef();

    StringBuilder sb = new StringBuilder();
    sb.append(ctx.CONST()).append(' ')
        .append(ctx.INT()).append(' ')
        .append(super.visit(cdefs.get(0)));

    for (int i = 1; i < cdefs.size(); i++) {
      sb.append(", ")
          .append(super.visit(cdefs.get(i)));
    }

    sb.append(ctx.SEMICOLON());

    return sb.toString();
  }

  @Override
  public String visitConstDef(SysYParser.ConstDefContext ctx) {
    var cexprs = ctx.constExpr();

    StringBuilder sb = new StringBuilder();
    sb.append(ctx.IDENT());

    for (var cexpr : cexprs) {
      sb.append('[')
          .append(super.visit(cexpr))
          .append(']');
    }

    sb.append(' ').append(ctx.ASSIGN())
        .append(' ').append(super.visit(ctx.constInitVal()));

    return sb.toString();
  }

  @Override
  public String visitConstExpr(SysYParser.ConstExprContext ctx) {
    return super.visit(ctx.expr());
  }

  @Override
  public String visitConstInitVal(SysYParser.ConstInitValContext ctx) {
    if (ctx.constExpr() != null)
      return super.visit(ctx.constExpr());

    var cvals = ctx.constInitVal();
    StringBuilder sb = new StringBuilder();

    sb.append(ctx.L_BRACE());
    if (!cvals.isEmpty()) {
      sb.append(super.visit(cvals.get(0)));
      for (int i = 1; i < cvals.size(); i++) {
        sb.append(", ")
            .append(super.visit(cvals.get(i)));
      }
    }
    sb.append(ctx.R_BRACE());

    return sb.toString();
  }

  @Override
  public String visitDecl(SysYParser.DeclContext ctx) {
    StringBuilder sb = new StringBuilder();
    sb.append(super.visit(ctx.getChild(0)));
    return sb.toString();
  }

  @Override
  public String visitExpr(SysYParser.ExprContext ctx) {
    StringBuilder sb = new StringBuilder();

    if (ctx.L_PAREN() != null && ctx.expr(0) != null) {
      sb.append(ctx.L_PAREN())
          .append(super.visit(ctx.expr(0)))
          .append(ctx.R_PAREN());
    } else if (ctx.lval() != null) {
      sb.append(super.visit(ctx.lval()));
    } else if (ctx.number() != null) {
      sb.append(super.visit(ctx.number()));
    } else if (ctx.IDENT() != null) {
      sb.append(ctx.IDENT()).append(ctx.L_PAREN());
      if (ctx.funcArgs() != null) {
        sb.append(super.visit(ctx.funcArgs()));
      }
      sb.append(ctx.R_PAREN());
    } else if (ctx.expr().size() == 1) {
      sb.append(ctx.getChild(0).getText())
          .append(super.visit(ctx.expr(0)));
    } else {
      sb.append(super.visit(ctx.expr(0))).append(' ')
          .append(ctx.getChild(1)).append(' ')
          .append(super.visit(ctx.expr(1)));
    }

    return sb.toString();
  }

  @Override
  public String visitFuncArg(SysYParser.FuncArgContext ctx) {
    return super.visit(ctx.expr());
  }

  @Override
  public String visitFuncArgs(SysYParser.FuncArgsContext ctx) {
    var args = ctx.funcArg();

    StringBuilder sb = new StringBuilder();
    sb.append(super.visit(args.get(0)));
    for (int i = 1; i < args.size(); i++) {
      sb.append(", ")
          .append(super.visit(args.get(i)));
    }

    return sb.toString();
  }

  @Override
  public String visitInitVal(SysYParser.InitValContext ctx) {
    if (ctx.expr() != null)
      return super.visit(ctx.expr());

    var vals = ctx.initVal();
    StringBuilder sb = new StringBuilder();

    sb.append(ctx.L_BRACE());
    if (!vals.isEmpty()) {
      sb.append(super.visit(vals.get(0)));
      for (int i = 1; i < vals.size(); i++) {
        sb.append(", ")
            .append(super.visit(vals.get(i)));
      }
    }
    sb.append(ctx.R_BRACE());

    return sb.toString();
  }

  @Override
  public String visitLval(SysYParser.LvalContext ctx) {
    StringBuilder sb = new StringBuilder();
    sb.append(ctx.IDENT());
    for (var expr : ctx.expr()) {
      sb.append('[')
          .append(super.visit(expr))
          .append(']');
    }

    return sb.toString();
  }

  @Override
  public String visitNumber(SysYParser.NumberContext ctx) {
    return ctx.INTEGER_CONST().getText();
  }

  @Override
  public String visitProgram(SysYParser.ProgramContext ctx) {
    return super.visit(ctx.compUnit());
  }

  @Override
  public String visitStmt(SysYParser.StmtContext ctx) {

    StringBuilder sb = new StringBuilder();

    if (ctx.lval() != null) {
      sb.append(super.visit(ctx.lval())).append(' ')
          .append(ctx.ASSIGN()).append(' ')
          .append(super.visit(ctx.expr())).append(ctx.SEMICOLON());
    } else if (ctx.RETURN() != null) {
      sb.append(ctx.RETURN());
      if (ctx.expr() != null) {
        sb.append(' ').append(super.visit(ctx.expr()));
      }
      sb.append(ctx.SEMICOLON());
    } else if (ctx.expr() != null) {
      if (ctx.expr() != null) {
        sb.append(super.visit(ctx.expr()));
      }
      sb.append(ctx.SEMICOLON());
    } else if (ctx.block() != null) {
      sb.append(super.visit(ctx.block()));
    } else if (ctx.IF() != null) {
      sb.append(ctx.IF()).append(' ').append(ctx.L_PAREN())
          .append(super.visit(ctx.cond())).append(ctx.R_PAREN());

      var ifStmt = ctx.stmt(0);
      if (ifStmt.block() != null) {
        sb.append(' ').append(super.visit(ifStmt));
      } else {
        indent++;
        sb.append('\n')
            .append(getIndentString()).append(super.visit(ifStmt));
        indent--;
      }

      if (ctx.ELSE() != null) {
        sb.append('\n')
            .append(getIndentString()).append(ctx.ELSE());

        var thenStmt = ctx.stmt(1);
        if (thenStmt.block() != null || thenStmt.IF() != null) {
          sb.append(' ').append(super.visit(thenStmt));
        } else {
          indent++;
          sb.append('\n')
              .append(getIndentString()).append(super.visit(thenStmt));
          indent--;
        }
      }
    } else if (ctx.WHILE() != null) {
      sb.append(ctx.WHILE()).append(' ').append(ctx.L_PAREN())
          .append(super.visit(ctx.cond())).append(ctx.R_PAREN());
      var whileStmt = ctx.stmt(0);
      if (whileStmt.block() != null) {
        sb.append(' ').append(super.visit(whileStmt));
      } else {
        indent++;
        sb.append('\n')
            .append(getIndentString()).append(super.visit(whileStmt));
        indent--;
      }
    } else if (ctx.BREAK() != null) {
      sb.append(ctx.BREAK()).append(ctx.SEMICOLON());
    } else if (ctx.CONTINUE() != null) {
      sb.append(ctx.CONTINUE()).append(ctx.SEMICOLON());
    } else {
      sb.append(ctx.SEMICOLON());
    }

    return sb.toString();
  }

  @Override
  public String visitVarDecl(SysYParser.VarDeclContext ctx) {
    var vdefs = ctx.varDef();

    StringBuilder sb = new StringBuilder();
    sb.append(ctx.INT()).append(' ')
        .append(super.visit(vdefs.get(0)));
    for (int i = 1; i < vdefs.size(); i++) {
      sb.append(", ")
          .append(super.visit(vdefs.get(i)));
    }

    sb.append(ctx.SEMICOLON());

    return sb.toString();
  }

  @Override
  public String visitVarDef(SysYParser.VarDefContext ctx) {
    StringBuilder sb = new StringBuilder();

    sb.append(ctx.IDENT());
    for (var cexpr : ctx.constExpr()) {
      sb.append('[')
          .append(super.visit(cexpr))
          .append(']');
    }
    if (ctx.initVal() != null) {
      sb.append(' ').append(ctx.ASSIGN()).append(' ')
          .append(super.visit(ctx.initVal()));
    }

    return sb.toString();
  }

}
