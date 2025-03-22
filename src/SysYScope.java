import java.util.HashMap;

public class SysYScope {
  private SysYScope fatherScope;
  private HashMap<String, Type> symbolTable;
  private String scopeName;

  public SysYScope(SysYScope father, String name) {
    fatherScope = father;
    symbolTable = new HashMap<>();
    scopeName = name;
  }

  public boolean hasSymbol(String name) {
    if (symbolTable.containsKey(name))
      return true;
    return fatherScope != null ? fatherScope.hasSymbol(name) : false;
  }

  public boolean currentHasSymbol(String name) {
    return symbolTable.containsKey(name);
  }

  public void addSymbol(String name, Type type) {
    symbolTable.put(name, type);
  }

  public Type getSymbol(String name) {
    if (symbolTable.containsKey(name))
      return symbolTable.get(name);
    return fatherScope != null ? fatherScope.getSymbol(name) : null;
  }

  public void setFatherScope(SysYScope scope) {
    fatherScope = scope;
  }

  public SysYScope getFatherScope() {
    return fatherScope;
  }

  public String getScopeName() {
    return scopeName;
  }
}
