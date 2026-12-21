package mindagent.agent;

import arc.util.Log;
import mindagent.config.AgentConfig;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.concurrent.TimeUnit;

/**
 * Manages an optional child {@code opencode serve --hostname 127.0.0.1 --port <port>} process
 * bound strictly to localhost with an ephemeral Basic-auth password when none is configured.
 */
public class OpenCodeProcessManager{
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AgentConfig config;
    private volatile Process process;
    private volatile int port = -1;
    private volatile String password = "";
    private volatile Thread shutdownHook;

    public OpenCodeProcessManager(AgentConfig config){
        this.config = config;
    }

    public synchronized void start(String workingDir) throws IOException{
        if(isAlive()) return;

        int freePort = findFreeLocalPort();
        String configuredPass = config.openCodePassword();
        String effectivePass = (configuredPass == null || configuredPass.trim().isEmpty())
            ? generatePassword()
            : configuredPass;
        String executable = resolveExecutable(config.openCodeExecutable());

        ProcessBuilder pb = new ProcessBuilder(
            executable, "serve",
            "--hostname", "127.0.0.1",
            "--port", String.valueOf(freePort)
        );
        pb.redirectErrorStream(true);
        pb.environment().put("OPENCODE_SERVER_PASSWORD", effectivePass);
        pb.environment().put("OPENCODE_SERVER_USERNAME", config.openCodeUsername());

        if(workingDir != null && !workingDir.trim().isEmpty()){
            File dir = new File(workingDir);
            if(dir.isDirectory()){
                pb.directory(dir);
            }
        }

        Process proc = pb.start();
        this.process = proc;
        this.port = freePort;
        this.password = effectivePass;

        Thread logDrain = new Thread(() -> drainLogs(proc), "mindagent-opencode-log");
        logDrain.setDaemon(true);
        logDrain.start();

        if(this.shutdownHook == null){
            Thread hook = new Thread(this::stop, "mindagent-opencode-shutdown");
            try{
                Runtime.getRuntime().addShutdownHook(hook);
                this.shutdownHook = hook;
            }catch(IllegalStateException ignored){
            }
        }

        Log.info("[MindAgent] Spawned managed opencode serve on 127.0.0.1:@ (pid=@)", freePort, safePid(proc));
    }

    public synchronized void stop(){
        Thread hook = this.shutdownHook;
        this.shutdownHook = null;
        if(hook != null && Thread.currentThread() != hook){
            try{
                Runtime.getRuntime().removeShutdownHook(hook);
            }catch(IllegalStateException | SecurityException ignored){
            }
        }

        Process proc = this.process;
        this.process = null;
        this.port = -1;

        if(proc == null) return;
        try{
            destroyDescendants(proc, false);
            proc.destroy();
            if(!proc.waitFor(1500, TimeUnit.MILLISECONDS)){
                destroyDescendants(proc, true);
                proc.destroyForcibly();
                proc.waitFor(1500, TimeUnit.MILLISECONDS);
            }
        }catch(Exception e){
            try{ proc.destroyForcibly(); }catch(Exception ignored){}
        }
    }

    public boolean isAlive(){
        Process p = this.process;
        return p != null && p.isAlive();
    }

    public String baseUrl(){
        return port > 0 ? "http://127.0.0.1:" + port : "";
    }

    public String password(){
        return password;
    }

    private static int findFreeLocalPort() throws IOException{
        try(ServerSocket ss = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))){
            return ss.getLocalPort();
        }
    }

    private static String resolveExecutable(String configured){
        String exec = (configured == null || configured.trim().isEmpty()) ? "opencode" : configured.trim();
        String os = System.getProperty("os.name", "").toLowerCase();
        if(os.contains("win") && exec.equalsIgnoreCase("opencode")){
            return "opencode.cmd";
        }
        return exec;
    }

    private static String generatePassword(){
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for(byte b : bytes){
            sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static void drainLogs(Process proc){
        try(BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))){
            String line;
            while((line = reader.readLine()) != null){
                if(!line.trim().isEmpty()){
                    Log.debug("[OpenCode] @", line);
                }
            }
        }catch(IOException ignored){
        }
    }

    private static long safePid(Process proc){
        try{
            Object pid = Process.class.getMethod("pid").invoke(proc);
            if(pid instanceof Long l) return l;
            if(pid instanceof Number n) return n.longValue();
        }catch(Throwable ignored){
        }
        return -1L;
    }

    private static void destroyDescendants(Process proc, boolean forcible){
        try{
            Object handle = Process.class.getMethod("toHandle").invoke(proc);
            if(handle == null) return;
            Object stream = handle.getClass().getMethod("descendants").invoke(handle);
            if(stream == null) return;
            Object iterObj = stream.getClass().getMethod("iterator").invoke(stream);
            if(iterObj instanceof java.util.Iterator<?> it){
                String methodName = forcible ? "destroyForcibly" : "destroy";
                while(it.hasNext()){
                    Object child = it.next();
                    if(child == null) continue;
                    try{
                        child.getClass().getMethod(methodName).invoke(child);
                    }catch(Throwable ignored){
                    }
                }
            }
            if(stream instanceof AutoCloseable c){
                try{ c.close(); }catch(Throwable ignored){}
            }
        }catch(Throwable ignored){
        }
    }
}
