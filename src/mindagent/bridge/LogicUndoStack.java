package mindagent.bridge;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Thread-safe per-building undo stack storing previous {@code LogicBlock} code snapshots.
 */
public class LogicUndoStack{
    public static final int DEFAULT_MAX_DEPTH = 20;

    private final int maxDepth;
    private final Map<Integer, Deque<String>> stacks = new HashMap<>();

    public LogicUndoStack(){
        this(DEFAULT_MAX_DEPTH);
    }

    public LogicUndoStack(int maxDepth){
        this.maxDepth = Math.max(1, maxDepth);
    }

    public synchronized void push(int packedPos, String previousCode){
        Deque<String> stack = stacks.computeIfAbsent(packedPos, k -> new ArrayDeque<>());
        while(stack.size() >= maxDepth){
            stack.removeFirst();
        }
        stack.addLast(previousCode == null ? "" : previousCode);
    }

    public synchronized Optional<String> pop(int packedPos){
        Deque<String> stack = stacks.get(packedPos);
        if(stack == null || stack.isEmpty()) return Optional.empty();
        String code = stack.removeLast();
        if(stack.isEmpty()){
            stacks.remove(packedPos);
        }
        return Optional.of(code);
    }

    public synchronized int depth(int packedPos){
        Deque<String> stack = stacks.get(packedPos);
        return stack == null ? 0 : stack.size();
    }

    public synchronized void clear(){
        stacks.clear();
    }
}
