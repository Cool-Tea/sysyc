import java.io.IOException;

import org.antlr.v4.runtime.CharStream;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
// import org.antlr.v4.runtime.Token;
// import org.antlr.v4.runtime.Vocabulary;
import org.antlr.v4.runtime.tree.ParseTree;

public class Main {
  // public static Vocabulary vocabulary = SysYLexer.VOCABULARY;

  // private static final boolean isHexadecimal(String number) {
  // return number.startsWith("0x") || number.startsWith("0X");
  // }

  // private static final boolean isOctal(String number) {
  // return number.startsWith("0") && number.length() > 1;
  // }

  // public static void printToken(Token t) {
  // int line = t.getLine();
  // int type = t.getType();
  // String name = vocabulary.getSymbolicName(type);
  // String value = t.getText();
  // if (name.equals("INTEGER_CONST")) {
  // int v = 0;
  // if (isHexadecimal(value)) {
  // v = Integer.valueOf(value.substring(2), 16);
  // } else if (isOctal(value)) {
  // v = Integer.valueOf(value.substring(1), 8);
  // } else {
  // v = Integer.valueOf(value);
  // }
  // value = Integer.toString(v);
  // }
  // System.err.println(String.format("%s %s at Line %d.", name, value, line));
  // }

  public static void main(String[] args) throws IOException {
    if (args.length == 0) {
      System.out.println("Must have at least one input file!");
      System.exit(1);
    }

    CharStream input = CharStreams.fromFileName(args[0]);
    SysYLexer sysYLexer = new SysYLexer(input);
    sysYLexer.removeErrorListeners();
    SysYLexerErrorListener sysYLexerErrorListener = new SysYLexerErrorListener();
    sysYLexer.addErrorListener(sysYLexerErrorListener);

    CommonTokenStream tokens = new CommonTokenStream(sysYLexer);
    SysYParser sysYParser = new SysYParser(tokens);
    sysYParser.removeErrorListeners();
    SysYParserErrorListener sysYParserErrorListener = new SysYParserErrorListener();
    sysYParser.addErrorListener(sysYParserErrorListener);

    ParseTree parseTree = sysYParser.program();

    if (sysYParserErrorListener.hasError()) {
      System.exit(1);
    }

    SysYSemanticChecker checker = new SysYSemanticChecker();
    checker.visit(parseTree);
    if (!checker.hasError()) {
      System.err.println("No semantic errors in the program!");
    }
  }
}
