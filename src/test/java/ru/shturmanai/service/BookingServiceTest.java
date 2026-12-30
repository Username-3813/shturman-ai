package ru.shturmanai.service;

import org.junit.jupiter.api.Test;
import ru.shturmanai.entity.BookingDetails;
import ru.shturmanai.exception.ConflictException;
import static org.junit.jupiter.api.Assertions.*;

class BookingServiceTest {
    @Test
    void removingOrDowngradingProtectionRequiresExplicitConsent() {
        var reserved=new BookingDetails(BookingDetails.Kind.TICKET,BookingDetails.Status.RESERVED,1,null,null,null);
        var paid=new BookingDetails(BookingDetails.Kind.TICKET,BookingDetails.Status.PURCHASED,1,null,null,null);
        assertThrows(ConflictException.class,()->BookingService.requireRelease(reserved,null,null));
        assertThrows(ConflictException.class,()->BookingService.requireRelease(paid,null,false));
        assertThrows(ConflictException.class,()->BookingService.requireRelease(paid,reserved,false));
        BookingService.requireRelease(reserved,paid,false);
        BookingService.requireRelease(paid,reserved,true);
        BookingService.requireRelease(paid,null,true);
        BookingService.requireRelease(null,null,false);
    }
}
