package ru.shturmanai.ai;

import ru.shturmanai.exception.ExternalServiceException;
import java.math.BigDecimal;
import java.util.*;

/** Provider-independent directed matrix session. No live adapter is enabled by default. */
public final class TravelTimeResolver {
    public static final int DEFAULT_CELL_LIMIT=2000;
    public enum State { CONFIRMED, NO_ROUTE, UNAVAILABLE, LIMIT }
    public record Pair(BigDecimal fromLat,BigDecimal fromLon,BigDecimal toLat,BigDecimal toLon,String mode) {
        public Pair {
            fromLat=coordinate(fromLat,90);fromLon=coordinate(fromLon,180);
            toLat=coordinate(toLat,90);toLon=coordinate(toLon,180);
            if(mode==null || !Set.of("WALK","OTHER","TAXI","CAR","BIKE","BUS","METRO","TRAM","TROLLEY","TRAIN").contains(mode))
                throw new IllegalArgumentException("Invalid route mode");
        }
        private static BigDecimal coordinate(BigDecimal value,int maximum) {
            if(value==null || value.abs().compareTo(BigDecimal.valueOf(maximum))>0)
                throw new IllegalArgumentException("Invalid coordinate");
            return value.stripTrailingZeros();
        }
    }
    public record Result(State state,Integer minutes) {
        public Result {
            if(state==null || (state==State.CONFIRMED && (minutes==null || minutes<1 || minutes>1440))
                    || (state!=State.CONFIRMED && minutes!=null)) throw new IllegalArgumentException("Invalid matrix result");
        }
        public static Result confirmed(int minutes){return new Result(State.CONFIRMED,minutes);}
        public static Result noRoute(){return new Result(State.NO_ROUTE,null);}
        public static Result unavailable(){return new Result(State.UNAVAILABLE,null);}
        public static Result limit(){return new Result(State.LIMIT,null);}
    }
    @FunctionalInterface
    public interface Provider {
        /** MUST be budget-gated before any real network call. No live provider is registered in V48. */
        Result lookup(Pair pair);
    }
    private final Provider provider;
    private final int limit;
    public TravelTimeResolver(Provider provider,int limit) {
        this.provider=Objects.requireNonNull(provider);
        if(limit<1 || limit>DEFAULT_CELL_LIMIT) throw new IllegalArgumentException("Invalid matrix limit");
        this.limit=limit;
    }
    public static TravelTimeResolver disabled(){return new TravelTimeResolver(pair->Result.unavailable(),DEFAULT_CELL_LIMIT);}
    public Session session(){return new Session();}

    public final class Session {
        private final Map<Pair,Result> cache=new LinkedHashMap<>();
        private int requested;
        public int requested(){return requested;}
        /** Preflight the complete cell set. An oversized batch will not send its prefix. */
        public Map<Pair,Result> lookupAll(Collection<Pair> pairs) {
            var unique=new LinkedHashSet<>(pairs);
            long missing=unique.stream().filter(p->!cache.containsKey(p)).count();
            if(missing>limit-requested) throw new AiResponseException("MATRIX_LIMIT: превышен предел ячеек");
            var result=new LinkedHashMap<Pair,Result>();
            for(Pair p:unique) result.put(p,lookup(p));
            return Collections.unmodifiableMap(result);
        }
        public Result lookup(Pair pair) {
            Objects.requireNonNull(pair);
            Result existing=cache.get(pair);
            if(existing!=null) return existing;
            if(requested>=limit) return Result.limit();
            requested++;
            Result result;
            try { result=provider.lookup(pair); }
            catch(ru.shturmanai.exception.ProviderBudgetException | ru.shturmanai.exception.AccountAccessException e) {throw e;}
            catch(ExternalServiceException e) {result=Result.unavailable();}
            if(result==null) result=Result.unavailable();
            cache.put(pair,result);
            return result;
        }
        /** Only a temporarily unavailable source may use the explicit supported local profile. */
        public ServerRulesRouteBuilder.TransportEstimate resolve(Pair pair,ServerRulesRouteBuilder.TransportEstimate fallback) {
            var r=lookup(pair);
            return switch(r.state()) {
                case CONFIRMED -> new ServerRulesRouteBuilder.TransportEstimate(pair.mode(),r.minutes(),false);
                case NO_ROUTE,LIMIT -> null;
                case UNAVAILABLE -> fallback!=null && fallback.estimate() && Objects.equals(fallback.mode(),pair.mode()) ? fallback:null;
            };
        }
    }
}
