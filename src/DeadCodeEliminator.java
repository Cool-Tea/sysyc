import org.bytedeco.llvm.LLVM.*;
import static org.bytedeco.llvm.global.LLVM.*;

import java.util.*;

public class DeadCodeEliminator extends Optimizer {

  static class Block {
    LLVMBasicBlockRef bb;
    HashSet<Block> pred = new HashSet<>();
    HashSet<Block> succ = new HashSet<>();

    public Block(LLVMBasicBlockRef bb) {
      this.bb = bb;
    }
  }

  private ArrayList<Block> blocks = new ArrayList<>();
  private HashMap<LLVMBasicBlockRef, Integer> blockIndex = new HashMap<>();

  public DeadCodeEliminator(LLVMModuleRef mod) {
    super(mod);
  }

  @Override
  public void optimize() {
    modified = false;
    for (LLVMValueRef func = LLVMGetFirstFunction(mod); func != null; func = LLVMGetNextFunction(func)) {
      collectBlocks(func);
      markUnreachable();
      eliminate();
      merge();
    }
  }

  private void collectBlocks(LLVMValueRef func) {
    int index = 0;
    for (LLVMBasicBlockRef bb = LLVMGetFirstBasicBlock(func); bb != null; bb = LLVMGetNextBasicBlock(bb)) {
      blockIndex.put(bb, index);
      Block block = new Block(bb);
      blocks.add(block);
      index++;
    }

    index = 0;
    for (LLVMBasicBlockRef bb = LLVMGetFirstBasicBlock(func); bb != null; bb = LLVMGetNextBasicBlock(bb)) {
      Block block = blocks.get(index);

      LLVMValueRef inst = LLVMGetBasicBlockTerminator(bb);
      int opcode = LLVMGetInstructionOpcode(inst);
      if (opcode == LLVMRet) {
      } else {
        int opnum = LLVMGetNumOperands(inst);
        if (opnum == 1) {
          LLVMBasicBlockRef next = LLVMValueAsBasicBlock(LLVMGetOperand(inst, 0));
          Block nextBlock = blocks.get(blockIndex.get(next));
          block.succ.add(nextBlock);
          nextBlock.pred.add(block);
        } else {
          for (int i = 1; i <= 2; i++) {
            LLVMBasicBlockRef next = LLVMValueAsBasicBlock(LLVMGetOperand(inst, i));
            Block nextBlock = blocks.get(blockIndex.get(next));
            block.succ.add(nextBlock);
            nextBlock.pred.add(block);
          }
        }
      }
      index++;
    }
  }

  private void markUnreachable() {
    for (Block block : blocks) {
      LLVMValueRef inst = LLVMGetBasicBlockTerminator(block.bb);
      int opcode = LLVMGetInstructionOpcode(inst);
      int opnum = LLVMGetNumOperands(inst);
      if (opcode == LLVMBr && opnum == 3) {
        LLVMValueRef cond = LLVMGetOperand(inst, 0);
        if (!isConstant(cond))
          continue;
        long value = LLVMConstIntGetZExtValue(cond);
        LLVMBasicBlockRef elze = LLVMValueAsBasicBlock(LLVMGetOperand(inst, 1));
        Block elzeBlock = blocks.get(blockIndex.get(elze));
        LLVMBasicBlockRef then = LLVMValueAsBasicBlock(LLVMGetOperand(inst, 2));
        Block thenBlock = blocks.get(blockIndex.get(then));
        if (value == 0) {
          block.succ.remove(thenBlock);
          thenBlock.pred.remove(block);
          foldBranch(inst, elze);
        } else {
          block.succ.remove(elzeBlock);
          elzeBlock.pred.remove(block);
          foldBranch(inst, then);
        }
      }
    }
  }

  private void foldBranch(LLVMValueRef inst, LLVMBasicBlockRef dest) {
    LLVMBasicBlockRef block = LLVMGetInstructionParent(inst);
    LLVMInstructionEraseFromParent(inst);
    LLVMBuilderRef builder = LLVMCreateBuilder();
    LLVMPositionBuilderAtEnd(builder, block);
    LLVMBuildBr(builder, dest);
    LLVMDisposeBuilder(builder);
    modified = true;
  }

  private void eliminate() {
    Queue<Block> toBeRemoved = new LinkedList<>();
    for (int i = 1; i < blocks.size(); i++) {
      Block block = blocks.get(i);
      if (block.pred.isEmpty()) {
        toBeRemoved.add(block);
      }
    }
    while (!toBeRemoved.isEmpty()) {
      Block block = toBeRemoved.poll();
      for (Block succ : block.succ) {
        succ.pred.remove(block);
        if (succ.pred.isEmpty())
          toBeRemoved.add(succ);
      }
      block.succ.clear();
      LLVMRemoveBasicBlockFromParent(block.bb);
      modified = true;
      block.bb = null;
    }
  }

  private void merge() {
    for (Block block : blocks) {
      if (block.bb == null || !isMergable(block))
        continue;
      Block pred = block.pred.iterator().next();
      if (pred.succ.size() > 1)
        continue;
      mergeBlocks(pred, block);
      modified = true;
    }
  }

  private void mergeBlocks(Block lhs, Block rhs) {
    lhs.succ.remove(lhs);
    lhs.succ.addAll(rhs.succ);
    for (Block succ : rhs.succ) {
      succ.pred.remove(rhs);
      succ.pred.add(lhs);
    }
    rhs.pred.clear();
    rhs.succ.clear();

    LLVMValueRef lhsBrInst = LLVMGetBasicBlockTerminator(lhs.bb);
    LLVMInstructionEraseFromParent(lhsBrInst);

    LLVMBuilderRef builder = LLVMCreateBuilder();
    LLVMPositionBuilderAtEnd(builder, lhs.bb);
    LLVMValueRef next = null;
    for (LLVMValueRef inst = LLVMGetFirstInstruction(rhs.bb); inst != null; inst = next) {
      next = LLVMGetNextInstruction(inst);
      LLVMInstructionRemoveFromParent(inst);
      LLVMInsertIntoBuilderWithName(builder, inst, getName(inst));
    }

    LLVMRemoveBasicBlockFromParent(rhs.bb);
    rhs.bb = null;
    LLVMDisposeBuilder(builder);
  }

  private static boolean isMergable(Block block) {
    return block.pred.size() == 1 && !block.pred.contains(block);
  }

  private static boolean isConstant(LLVMValueRef value) {
    return LLVMIsAConstantInt(value) != null;
  }

  public static String getName(LLVMBasicBlockRef block) {
    return LLVMGetBasicBlockName(block).getString();
  }

  private static String getName(LLVMValueRef value) {
    return LLVMGetValueName(value).getString();
  }
}
