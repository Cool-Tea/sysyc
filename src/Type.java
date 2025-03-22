import java.util.ArrayList;
import java.util.List;

public class Type {
  public boolean isSameType(Type rhs) {
    return false;
  }

  static public class IntType extends Type {
    @Override
    public boolean isSameType(Type rhs) {
      return rhs instanceof IntType;
    }
  }

  static public class VoidType extends Type {
    @Override
    public boolean isSameType(Type rhs) {
      return rhs instanceof VoidType;
    }
  }

  static public class ArrayType extends Type {
    private Type elementType;

    public ArrayType(Type elemType) {
      this.elementType = elemType;
    }

    public Type getElemenType() {
      return elementType;
    }

    @Override
    public boolean isSameType(Type rhs) {
      if (!(rhs instanceof ArrayType))
        return false;

      ArrayType p1 = this;
      ArrayType p2 = (ArrayType) rhs;
      while (p1 != null && p2 != null) {
        p1 = (ArrayType) p1.elementType;
        p2 = (ArrayType) p2.elementType;
      }
      return p1 == null && p2 == null;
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

    @Override
    public boolean isSameType(Type rhs) {
      return rhs instanceof FuncType;
    }
  }
}
