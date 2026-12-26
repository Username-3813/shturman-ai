package ru.shturmanai.service;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import ru.shturmanai.service.provider.ProviderOperation;
import java.lang.management.ManagementFactory;
import java.util.*;
import java.util.concurrent.atomic.LongAdder;

/** Низкокардинальные счётчики только текущего процесса, без путей, пользователей и текста исключений. */
@Component
public class OpsRuntimeMetrics {
    private final ObjectProvider<MeterRegistry> meters;
    private final Map<ProviderOperation,Counters> provider=new EnumMap<>(ProviderOperation.class);
    private static final class Counters {
        final LongAdder returned=new LongAdder(),failed=new LongAdder(),denied=new LongAdder();
    }
    public OpsRuntimeMetrics(ObjectProvider<MeterRegistry> meters) {
        this.meters=meters;
        for(var operation:ProviderOperation.values()) provider.put(operation,new Counters());
    }
    public void denied(ProviderOperation operation) {provider.get(operation).denied.increment();}
    public void finished(ProviderOperation operation,boolean returned) {
        var c=provider.get(operation);if(returned)c.returned.increment();else c.failed.increment();
    }
    public record ProviderCounter(String operation,long returned,long exceptions,long deniedBeforeSend) {}
    public record RuntimeSnapshot(long uptimeSeconds,long heapUsedBytes,long heapMaxBytes,boolean httpMetricsAvailable,
                                  long httpRequests,long http4xx,long http5xx,List<ProviderCounter> providers) {}

    public RuntimeSnapshot snapshot() {
        var registry=meters.getIfAvailable();
        long all=0,client=0,server=0;
        if(registry!=null) for(var timer:registry.find("http.server.requests").timers()) {
            long count=timer.count();all+=count;
            String status=timer.getId().getTag("status");
            if(status!=null && status.length()==3) {
                if(status.charAt(0)=='4') client+=count;
                if(status.charAt(0)=='5') server+=count;
            }
        }
        var runtime=Runtime.getRuntime();
        var rows=provider.entrySet().stream().map(e->new ProviderCounter(e.getKey().name(),e.getValue().returned.sum(),
                e.getValue().failed.sum(),e.getValue().denied.sum())).toList();
        return new RuntimeSnapshot(ManagementFactory.getRuntimeMXBean().getUptime()/1000,
                runtime.totalMemory()-runtime.freeMemory(),runtime.maxMemory(),registry!=null,all,client,server,rows);
    }
}
