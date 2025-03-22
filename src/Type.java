import java.util.ArrayList;
import java.util.List;

public class Type {
  static public class IntType extends Type {
  }

  static public class VoidType extends Type {
  }

  static public class ArrayType extends Type {
    private Type elementType;

    public ArrayType(Type elemType) {
      this.elementType = elemType;
    }

    public Type getElemenType() {
      return elementType;
    }
  }

  static public class FuncType extends Type {
    private Type returnType;
    private List<Type> paramTypes;

    public FuncType(Type retType) {
      this.returnType = retType;
      paramTypes = new ArrayList<>();
    }

    public FuncType addParamType(Type paramType) {
      paramTypes.add(paramType);
      return this;
    }

    public Type getReturnType() {
      return returnType;
    }

    public List<Type> getParamTypes() {
      return paramTypes;
    }
  }
}
