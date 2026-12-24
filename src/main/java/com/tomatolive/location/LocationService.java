package com.tomatolive.location;

import java.util.*;
import org.springframework.data.geo.*;
import org.springframework.data.redis.connection.RedisGeoCommands.GeoSearchCommandArgs;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class LocationService {
    public record Nearby(Long riderId, double km) {}

    static final String GEO = "riders:geo", SEEN = "riders:seen";
    static final long OFFLINE_MS = 60_000;
    private final StringRedisTemplate redis;

    LocationService(StringRedisTemplate redis) { this.redis = redis; }

    public void update(long riderId, double lat, double lng) {
        String id = String.valueOf(riderId);
        redis.opsForGeo().add(GEO, new Point(lng, lat), id);
        redis.opsForZSet().add(SEEN, id, System.currentTimeMillis());
    }

    /** Latest {lat, lng}, or null if the rider is offline. */
    public double[] position(long riderId) {
        Double seen = redis.opsForZSet().score(SEEN, String.valueOf(riderId));
        if (seen == null || seen < System.currentTimeMillis() - OFFLINE_MS) return null;
        var p = redis.opsForGeo().position(GEO, String.valueOf(riderId));
        if (p == null || p.isEmpty() || p.get(0) == null) return null;
        return new double[]{p.get(0).getY(), p.get(0).getX()};
    }

    public List<Nearby> nearby(double lat, double lng, double radiusKm, int limit) {
        var found = redis.opsForGeo().search(GEO, GeoReference.fromCoordinate(lng, lat),
                new Distance(radiusKm, Metrics.KILOMETERS),
                GeoSearchCommandArgs.newGeoSearchArgs().includeDistance().sortAscending().limit(limit));
        if (found == null) return List.of();
        long cutoff = System.currentTimeMillis() - OFFLINE_MS;
        List<Nearby> out = new ArrayList<>();
        for (var r : found) {
            String id = r.getContent().getName();
            Double seen = redis.opsForZSet().score(SEEN, id);
            if (seen != null && seen >= cutoff) out.add(new Nearby(Long.valueOf(id), r.getDistance().getValue()));
        }
        return out;
    }

    @Scheduled(fixedDelay = 10_000)
    void dropOffline() {
        var stale = redis.opsForZSet().rangeByScore(SEEN, 0, System.currentTimeMillis() - OFFLINE_MS);
        if (stale == null || stale.isEmpty()) return;
        String[] ids = stale.toArray(new String[0]);
        redis.opsForGeo().remove(GEO,  ids);
        redis.opsForZSet().remove(SEEN, (Object[]) ids);
    }
}