package mindagent.mcp;

import arc.util.serialization.Jval;
import mindagent.config.AgentConfig;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Embedded localhost-only MCP HTTP/1.1 server implemented purely on {@code java.base}
 * ({@link ServerSocket} / {@link Socket}) so it runs inside Mindustry's stripped jlink JRE.
 */
public class McpHttpServer{
    private static final int MAX_REQUEST_LINE_BYTES = 8 * 1024;
    private static final int MAX_HEADER_BYTES = 16 * 1024;
    private static final int MAX_HEADERS = 100;
    private static final int MAX_REQUEST_BYTES = 1024 * 1024; // 1 MiB
    private static final String BEARER_PREFIX = "Bearer ";

    private final AgentConfig config;
    private final ToolRegistry registry;
    private final McpJsonRpcHandler rpcHandler;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile ServerSocket serverSocket;
    private volatile ExecutorService executor;
    private volatile Thread acceptThread;
    private volatile int actualPort = -1;

    public McpHttpServer(AgentConfig config, ToolRegistry registry, ToolContext context){
        this.config = config;
        this.registry = registry;
        this.rpcHandler = new McpJsonRpcHandler(registry, context);
    }

    public synchronized void start() throws IOException{
        if(running.get()) return;

        int requestedPort = config.mcpPort();
        ServerSocket ss = new ServerSocket(requestedPort, 32, InetAddress.getByName("127.0.0.1"));
        AtomicInteger threadNum = new AtomicInteger(1);
        ExecutorService exec = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "mindagent-mcp-worker-" + threadNum.getAndIncrement());
            t.setDaemon(true);
            return t;
        });

        this.serverSocket = ss;
        this.executor = exec;
        this.actualPort = ss.getLocalPort();
        this.running.set(true);

        Thread acceptor = new Thread(() -> acceptLoop(ss, exec), "mindagent-mcp-accept");
        acceptor.setDaemon(true);
        this.acceptThread = acceptor;
        acceptor.start();
    }

    public synchronized void stop(){
        running.set(false);
        ServerSocket ss = this.serverSocket;
        ExecutorService exec = this.executor;
        Thread acceptor = this.acceptThread;
        this.serverSocket = null;
        this.executor = null;
        this.acceptThread = null;
        this.actualPort = -1;

        if(ss != null){
            try{
                ss.close();
            }catch(IOException ignored){
            }
        }
        if(acceptor != null){
            acceptor.interrupt();
        }
        if(exec != null){
            exec.shutdownNow();
        }
    }

    public boolean isRunning(){
        return running.get() && serverSocket != null && !serverSocket.isClosed() && actualPort > 0;
    }

    public int actualPort(){
        return actualPort;
    }

    public String mcpUrl(){
        return actualPort > 0 ? "http://127.0.0.1:" + actualPort + "/mcp" : "";
    }

    private void acceptLoop(ServerSocket ss, ExecutorService exec){
        while(running.get()){
            try{
                Socket client = ss.accept();
                if(!running.get()){
                    closeQuietly(client);
                    break;
                }
                client.setSoTimeout(10_000);
                exec.execute(() -> handleConnection(client));
            }catch(SocketException e){
                if(!running.get()) break;
            }catch(IOException e){
                if(!running.get()) break;
            }catch(RuntimeException e){
                if(!running.get()) break;
            }
        }
    }

    private void handleConnection(Socket socket){
        try(Socket s = socket;
            BufferedInputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream()){

            String requestLine = readAsciiLine(in, MAX_REQUEST_LINE_BYTES);
            if(requestLine == null || requestLine.isEmpty()){
                return;
            }

            String[] parts = requestLine.split(" ");
            if(parts.length < 2){
                sendJson(out, 400, "{\"error\":\"BAD_REQUEST\"}");
                return;
            }
            String method = parts[0].trim();
            String rawTarget = parts[1].trim();
            int qIdx = rawTarget.indexOf('?');
            String path = qIdx >= 0 ? rawTarget.substring(0, qIdx) : rawTarget;

            Map<String, String> headers = readHeaders(in);
            if(headers == null){
                sendJson(out, 400, "{\"error\":\"BAD_HEADERS\"}");
                return;
            }

            if("/health".equals(path)){
                if(!"GET".equalsIgnoreCase(method)){
                    sendJson(out, 405, "{\"error\":\"METHOD_NOT_ALLOWED\"}");
                    return;
                }
                handleHealth(out);
                return;
            }

            if("/mcp".equals(path)){
                if(!"POST".equalsIgnoreCase(method)){
                    sendJson(out, 405, "{\"error\":\"METHOD_NOT_ALLOWED\"}");
                    return;
                }
                handleMcp(in, headers, out);
                return;
            }

            sendJson(out, 404, "{\"error\":\"NOT_FOUND\"}");
        }catch(IOException ignored){
        }
    }

    private void handleHealth(OutputStream out) throws IOException{
        Jval body = Jval.newObject();
        body.put("status", "ok");
        body.put("server", McpJsonRpcHandler.SERVER_NAME);
        body.put("version", McpJsonRpcHandler.SERVER_VERSION);
        body.put("enabledTools", registry.sizeEnabled());
        sendJson(out, 200, body.toString(Jval.Jformat.plain));
    }

    private void handleMcp(InputStream in, Map<String, String> headers, OutputStream out) throws IOException{
        if(!isAuthorized(headers)){
            sendJson(out, 401, "{\"error\":\"UNAUTHORIZED\",\"message\":\"Missing or invalid Bearer token\"}");
            return;
        }

        byte[] bodyBytes;
        try{
            bodyBytes = readBody(in, headers);
        }catch(PayloadTooLargeException e){
            sendJson(out, 413, "{\"error\":\"PAYLOAD_TOO_LARGE\",\"message\":\"Request exceeds 1 MiB limit\"}");
            return;
        }catch(IllegalArgumentException e){
            sendJson(out, 400, "{\"error\":\"BAD_REQUEST\",\"message\":\"Malformed request body\"}");
            return;
        }

        String rawBody = new String(bodyBytes, StandardCharsets.UTF_8);
        McpJsonRpcHandler.Response response = rpcHandler.handle(rawBody);
        if(response.httpStatus() == 202 && (response.body() == null || response.body().isEmpty())){
            sendNoContent(out, 202);
            return;
        }
        sendJson(out, response.httpStatus(), response.body());
    }

    private boolean isAuthorized(Map<String, String> headers){
        String header = headers.get("authorization");
        if(header == null || header.length() < BEARER_PREFIX.length()
            || !header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())){
            return false;
        }
        String presented = header.substring(BEARER_PREFIX.length()).trim();
        String expected = config.sessionToken();
        if(presented.isEmpty() || expected == null || expected.isEmpty()) return false;
        return MessageDigest.isEqual(
            presented.getBytes(StandardCharsets.UTF_8),
            expected.getBytes(StandardCharsets.UTF_8)
        );
    }

    private static Map<String, String> readHeaders(InputStream in) throws IOException{
        Map<String, String> headers = new HashMap<>();
        int totalBytes = 0;
        for(int i = 0; i < MAX_HEADERS; i++){
            String line = readAsciiLine(in, MAX_HEADER_BYTES - totalBytes);
            if(line == null) return null;
            if(line.isEmpty()) return headers;
            totalBytes += line.length() + 2;
            if(totalBytes > MAX_HEADER_BYTES) return null;
            int colon = line.indexOf(':');
            if(colon <= 0) return null;
            String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(colon + 1).trim();
            headers.put(name, value);
        }
        return null;
    }

    private static byte[] readBody(InputStream in, Map<String, String> headers) throws IOException, PayloadTooLargeException{
        String transferEncoding = headers.get("transfer-encoding");
        if(transferEncoding != null && transferEncoding.toLowerCase(Locale.ROOT).contains("chunked")){
            return readChunkedBody(in);
        }
        String contentLengthRaw = headers.get("content-length");
        if(contentLengthRaw == null || contentLengthRaw.isEmpty()){
            return new byte[0];
        }
        long length;
        try{
            length = Long.parseLong(contentLengthRaw.trim());
        }catch(NumberFormatException e){
            throw new IllegalArgumentException("Invalid Content-Length");
        }
        if(length < 0){
            throw new IllegalArgumentException("Negative Content-Length");
        }
        if(length > MAX_REQUEST_BYTES){
            throw new PayloadTooLargeException();
        }
        byte[] buf = new byte[(int)length];
        int offset = 0;
        while(offset < buf.length){
            int n = in.read(buf, offset, buf.length - offset);
            if(n == -1) throw new IllegalArgumentException("Unexpected EOF");
            offset += n;
        }
        return buf;
    }

    private static byte[] readChunkedBody(InputStream in) throws IOException, PayloadTooLargeException{
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int total = 0;
        while(true){
            String sizeLine = readAsciiLine(in, 256);
            if(sizeLine == null) throw new IllegalArgumentException("Unexpected EOF in chunk header");
            int semi = sizeLine.indexOf(';');
            String hex = (semi >= 0 ? sizeLine.substring(0, semi) : sizeLine).trim();
            int chunkSize;
            try{
                chunkSize = Integer.parseInt(hex, 16);
            }catch(NumberFormatException e){
                throw new IllegalArgumentException("Invalid chunk size");
            }
            if(chunkSize < 0) throw new IllegalArgumentException("Negative chunk size");
            if(chunkSize == 0){
                // Drain optional trailer headers until blank line.
                for(int i = 0; i < MAX_HEADERS; i++){
                    String trailer = readAsciiLine(in, 1024);
                    if(trailer == null || trailer.isEmpty()) break;
                }
                return out.toByteArray();
            }
            if(chunkSize > MAX_REQUEST_BYTES - total){
                throw new PayloadTooLargeException();
            }
            byte[] buf = new byte[Math.min(chunkSize, 4096)];
            int remaining = chunkSize;
            while(remaining > 0){
                int n = in.read(buf, 0, Math.min(buf.length, remaining));
                if(n == -1) throw new IllegalArgumentException("Unexpected EOF in chunk body");
                out.write(buf, 0, n);
                remaining -= n;
                total += n;
            }
            // Consume trailing CRLF (or LF) after chunk data.
            readAsciiLine(in, 16);
        }
    }

    private static String readAsciiLine(InputStream in, int maxBytes) throws IOException{
        if(maxBytes <= 0) return null;
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int b;
        boolean seenAny = false;
        while((b = in.read()) != -1){
            seenAny = true;
            if(b == '\n'){
                break;
            }
            if(b != '\r'){
                if(line.size() >= maxBytes){
                    return null;
                }
                line.write(b);
            }
        }
        if(!seenAny && b == -1) return null;
        return new String(line.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static void sendNoContent(OutputStream out, int status) throws IOException{
        String header = "HTTP/1.1 " + status + " " + reasonPhrase(status) + "\r\n"
            + "Content-Length: 0\r\n"
            + "Connection: close\r\n"
            + "\r\n";
        out.write(header.getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    private static void sendJson(OutputStream out, int status, String body) throws IOException{
        byte[] bytes = (body == null ? "" : body).getBytes(StandardCharsets.UTF_8);
        String header = "HTTP/1.1 " + status + " " + reasonPhrase(status) + "\r\n"
            + "Content-Type: application/json; charset=utf-8\r\n"
            + "Content-Length: " + bytes.length + "\r\n"
            + "Connection: close\r\n"
            + "\r\n";
        out.write(header.getBytes(StandardCharsets.ISO_8859_1));
        out.write(bytes);
        out.flush();
    }

    private static String reasonPhrase(int status){
        return switch(status){
            case 200 -> "OK";
            case 202 -> "Accepted";
            case 400 -> "Bad Request";
            case 401 -> "Unauthorized";
            case 404 -> "Not Found";
            case 405 -> "Method Not Allowed";
            case 413 -> "Payload Too Large";
            default -> "Internal Server Error";
        };
    }

    private static void closeQuietly(Socket s){
        try{ s.close(); }catch(IOException ignored){}
    }

    private static final class PayloadTooLargeException extends Exception{}
}
