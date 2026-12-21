package mindagent.bridge;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe token-bucket rate limiter protecting outbound {@code Call.*} packets
 * from tripping multiplayer anti-spam limits.
 */
public class ActionRateLimiter{
    private static final class Bucket{
        final double capacity;
        final double refillPerSec;
        double tokens;
        long lastNanos;

        Bucket(double capacity, double refillPerSec){
            this.capacity = capacity;
            this.refillPerSec = refillPerSec;
            this.tokens = capacity;
            this.lastNanos = System.nanoTime();
        }

        synchronized boolean tryConsume(int cost){
            if(cost <= 0) return true;
            long now = System.nanoTime();
            double elapsedSec = Math.max(0d, (now - lastNanos) / 1_000_000_000d);
            lastNanos = now;
            tokens = Math.min(capacity, tokens + elapsedSec * refillPerSec);
            if(tokens >= cost){
                tokens -= cost;
                return true;
            }
            return false;
        }
    }

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

    public ActionRateLimiter(){
        configure("build_plan", 20, 10);
        configure("tile_config", 8, 4);
        configure("chat", 3, 0.5);
        configure("ping", 4, 1);
        configure("unit_command", 10, 5);
    }

    public void configure(String category, double capacity, double refillPerSec){
        if(category == null || category.trim().isEmpty()) return;
        buckets.put(category, new Bucket(Math.max(1d, capacity), Math.max(0.01d, refillPerSec)));
    }

    public boolean tryAcquire(String category){
        return tryAcquire(category, 1);
    }

    public boolean tryAcquire(String category, int cost){
        if(category == null) return false;
        Bucket bucket = buckets.computeIfAbsent(category, k -> new Bucket(5, 2));
        return bucket.tryConsume(cost);
    }
}
