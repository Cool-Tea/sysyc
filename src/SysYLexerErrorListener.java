import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;

public class SysYLexerErrorListener extends BaseErrorListener {
  private boolean hasError = false;

  public boolean hasError() {
    return hasError;
  }

  @Override
  public void syntaxError(Recognizer<?, ?> recognizer, Object offendingSymbol, int line, int charPositionInLine,
      String msg,
      RecognitionException e) {
    hasError = true;
    System.out.println(String.format("Error type A at Line %d: %s.", line, msg));
  }

}
