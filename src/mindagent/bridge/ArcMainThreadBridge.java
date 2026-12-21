package mindagent.bridge;

import arc.Core;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * {@link MainThreadBridge} backed by {@link Core#app#post(Runnable)}.
 */
public class ArcMainThreadBridge implements MainThreadBridge{
    private volatile Thread mainThread;

    public void markMainThread(){
        this.mainThread = Thread.currentThread();
    }

    @Override
    public <T> T call(Callable<T> task, long timeoutMs) throws Exception{
        if(task == null) throw new IllegalArgumentException("task must not be null");
        if(Thread.currentThread() == mainThread || Core.app == null){
            return task.call();
        }

        CompletableFuture<T> future = new CompletableFuture<>();
        Core.app.post(() -> {
            try{
                future.complete(task.call());
            }catch(Throwable t){
                future.completeExceptionally(t);
            }
        });

        try{
            return future.get(Math.max(100L, timeoutMs), TimeUnit.MILLISECONDS);
        }catch(TimeoutException e){
            future.cancel(false);
            throw new TimeoutException("Main-thread task timed out after " + timeoutMs + " ms");
        }catch(ExecutionException e){
            Throwable cause = e.getCause();
            if(cause instanceof Exception ex) throw ex;
            if(cause instanceof Error err) throw err;
            throw new RuntimeException(cause);
        }
    }

    @Override
    public void post(Runnable task){
        if(task == null) return;
        if(Core.app == null || Thread.currentThread() == mainThread){
            task.run();
        }else{
            Core.app.post(task);
        }
    }
}
