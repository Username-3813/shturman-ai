package ru.shturmanai.service.catalog;

import org.junit.jupiter.api.Test;
import ru.shturmanai.dto.request.PublishRouteRequest;
import ru.shturmanai.ai.TravelerPreferences.Category;
import ru.shturmanai.entity.*;
import ru.shturmanai.exception.BadRequestException;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class PublicRouteSnapshotTest {
    private Trip trip() {
        var t=new Trip();t.setOwnerId(19L);t.setId(42L);t.setCity("Казань");t.setTitle("PRIVATE_TRIP");
        t.setStartDate(LocalDate.of(2027,5,10));t.setEndDate(LocalDate.of(2027,5,11));
        t.setBudget(BigDecimal.valueOf(100000));t.setAdultsCount(2);t.setChildrenCount(1);t.normalizeGroup();
        t.setInterests(List.of("PRIVATE_PROFILE"));return t;
    }
    private DayPlan day() {
        var d=new DayPlan();d.setId(33L);d.setDayNumber(1);d.setDate(LocalDate.of(2027,5,10));d.setTitle("PRIVATE_DAY");return d;
    }
    private RoutePoint place(boolean verified) {
        var p=new RoutePoint();p.setId(34L);p.setDayPlanId(33L);p.setType(PointType.ATTRACTION);
        p.setName(verified?"Музей":"PRIVATE_PLACE");p.setAddress("PRIVATE_ADDRESS");p.setDescription("PRIVATE_DESCRIPTION");
        p.setStartTime(LocalTime.of(9,43));p.setLatitude(BigDecimal.valueOf(55.79));p.setLongitude(BigDecimal.valueOf(49.10));
        if(verified) {p.setDgisId("verified-1");p.setCatalogVerifiedAt(LocalDateTime.of(2026,12,25,10,0));}
        p.setCostEstimate(BigDecimal.valueOf(900));p.setVisitPrice(new PriceTerms(PriceTerms.Quality.APPROXIMATE,PriceTerms.Unit.PER_GROUP,null,null,null));
        return p;
    }
    private PublishRouteRequest request(Boolean consent,List<Category> categories) {
        return new PublishRouteRequest(1L,"Музеи","Культурный маршрут",categories,true,consent);
    }

    @Test
    void snapshotContainsOnlyExplicitFieldsAndVerifiedPlacesWithRelativeDays() {
        var s=PublicRouteSnapshot.capture(trip(),List.of(day()),List.of(place(true)),request(true,List.of(Category.MUSEUMS)));
        assertEquals(2,s.duration());assertEquals(1,s.attractions());
        assertEquals(PublicRoute.GroupKind.FAMILY,s.groupKind());assertEquals(PublicRoute.Season.SPRING,s.season());
        assertEquals(new BigDecimal("300.00"),s.budget());assertEquals(Integer.valueOf(100),s.completeness());
        assertEquals(2,s.days().size());assertTrue(s.days().getLast().places().isEmpty());
        String json=JsonMapper.builder().build().writeValueAsString(s);
        assertFalse(json.contains("PRIVATE"));assertFalse(json.contains("2027-05-10"));assertFalse(json.contains("09:43"));
        assertTrue(json.contains("verified-1"));assertTrue(json.contains("Музей"));
    }

    @Test
    void unknownPriceOrPrivatePointDoesNotBecomeAZeroBudget() {
        var point=place(true);point.setVisitPrice(PriceTerms.unknown());point.setCostEstimate(null);
        var unknown=PublicRouteSnapshot.capture(trip(),List.of(day()),List.of(point),request(true,null));
        assertNull(unknown.budget());assertEquals(Integer.valueOf(0),unknown.completeness());
        var privatePoint=PublicRouteSnapshot.capture(trip(),List.of(day()),List.of(place(true),place(false)),request(true,List.of()));
        assertNull(privatePoint.budget());assertNull(privatePoint.completeness());assertEquals(1,privatePoint.days().getFirst().places().size());
    }

    @Test
    void noConsentDuplicateCategoriesAndUnverifiedRoutesRejected() {
        assertThrows(BadRequestException.class,()->PublicRouteSnapshot.capture(trip(),List.of(day()),List.of(place(true)),request(null,null)));
        assertThrows(BadRequestException.class,()->PublicRouteSnapshot.capture(trip(),List.of(day()),List.of(place(true)),request(true,List.of(Category.MUSEUMS,Category.MUSEUMS))));
        assertThrows(BadRequestException.class,()->PublicRouteSnapshot.capture(trip(),List.of(day()),List.of(place(false)),request(true,List.of())));
    }
}
