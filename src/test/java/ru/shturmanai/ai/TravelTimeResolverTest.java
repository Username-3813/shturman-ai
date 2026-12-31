package ru.shturmanai.ai;

import org.junit.jupiter.api.Test;
import ru.shturmanai.entity.SelectionMode;
import ru.shturmanai.exception.ExternalServiceException;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class TravelTimeResolverTest {
    private static BigDecimal d(String x){return new BigDecimal(x);}
    private static TravelTimeResolver.Pair pair(String a,String b,String mode){
        return new TravelTimeResolver.Pair(d(a),d("49.1"),d(b),d("49.1"),mode);
    }
    @Test void confirmedDirectionAndModeAreSeparateAndDatesReuseIdenticalCells(){
        var count=new AtomicInteger();
        var session=new TravelTimeResolver(p->TravelTimeResolver.Result.confirmed(count.incrementAndGet()*10),2000).session();
        var a=pair("55.79","55.8","WALK");
        var reverse=pair("55.8","55.79","WALK");
        var taxi=pair("55.79","55.8","TAXI");
        assertEquals(10,session.lookup(a).minutes());
        assertEquals(10,session.lookup(pair("55.7900","55.800","WALK")).minutes());
        assertEquals(20,session.lookup(reverse).minutes());
        assertEquals(30,session.lookup(taxi).minutes());
        assertEquals(3,count.get());
    }
    @Test void knownNoRouteCannotBeSubstitutedByEstimateButOutageCan(){
        var p=pair("55.79","55.8","WALK");
        var fallback=new ServerRulesRouteBuilder.TransportEstimate("WALK",39,true);
        assertNull(new TravelTimeResolver(x->TravelTimeResolver.Result.noRoute(),2000).session().resolve(p,fallback));
        assertEquals(fallback,new TravelTimeResolver(x->{throw new ExternalServiceException("TEST_TIMEOUT");},2000).session().resolve(p,fallback));
        var confirmed=new TravelTimeResolver(x->TravelTimeResolver.Result.confirmed(7),2000).session().resolve(p,fallback);
        assertEquals(7,confirmed.minutes());assertFalse(confirmed.estimate());
        assertNull(TravelTimeResolver.disabled().session().resolve(p,null));
    }
    @Test void batchOf2016CellsIsRejectedBeforeFirstRequest(){
        var count=new AtomicInteger();
        var session=new TravelTimeResolver(p->{count.incrementAndGet();return TravelTimeResolver.Result.unavailable();},2000).session();
        var pairs=new ArrayList<TravelTimeResolver.Pair>();
        for(int i=0;i<2016;i++) pairs.add(pair("55.79",BigDecimal.valueOf(550000+i,4).toPlainString(),"WALK"));
        assertThrows(AiResponseException.class,()->session.lookupAll(pairs));
        assertEquals(0,count.get());
        assertEquals(2000,session.lookupAll(pairs.subList(0,2000)).size());
        assertEquals(2000,count.get());
        assertEquals(TravelTimeResolver.State.LIMIT,session.lookup(pairs.get(2000)).state());
        assertEquals(2000,count.get());
    }
    @Test void plannerUsesConfirmedTravelTimeAndNeverInventsMoney(){
        var rules=new ServerRulesRouteBuilder(new TravelTimeResolver(p->TravelTimeResolver.Result.confirmed(7),2000));
        var r=CatalogGenerationTest.request(null,10);
        var a=CatalogGenerationTest.place("a","Музей А","55.79");
        var b=CatalogGenerationTest.place("b","Музей Б","55.791");
        var raw=rules.buildByDay(r,Map.of(r.startDate(),List.of(a,b)),SelectionMode.AI,List.of());
        assertTrue(raw.contains("(MATRIX)"));assertTrue(raw.contains("\"minutes\":7"));assertTrue(raw.contains("\"cost\":null"));
    }
}
