package ru.shturmanai.security;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

/** Фиксированное минутное окно на экземпляр приложения. Память ограничена общим лимитом. */
public final class DemoRateLimiter {
    private final int perIp;
    private final int global;
    private final Clock clock;
    private final Map<String,Integer> counts=new HashMap<>();
    private long minute=Long.MIN_VALUE;
    private int total;

    public DemoRateLimiter(int perIp,int global,Clock clock) {
        if(perIp<1 || perIp>1000 || global<perIp || global>10000)
            throw new IllegalArgumentException("Invalid demo limits");
        this.perIp=perIp;this.global=global;this.clock=clock;
    }

    /** 0 — принято, положительное число — Retry-After. Отказы не создают новые записи. */
    public synchronized int retryAfter(String ip) {
        long seconds=clock.instant().getEpochSecond();
        long window=Math.floorDiv(seconds,60);
        if(window!=minute) {minute=window;counts.clear();total=0;}
        String key=ip==null?"unknown":ip;
        int local=counts.getOrDefault(key,0);
        if(total>=global || local>=perIp) return 60-Math.floorMod(seconds,60);
        counts.put(key,local+1);total++;
        return 0;
    }
}
