package io.replayguard.shop;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class PricingTest {
    @Test
    void roundsDiscountAndTaxPerLineAfterApplyingTheCoupon() {
        var pen = new Pricing.Line("PEN", new BigDecimal("9.99"), 1, new BigDecimal("5"));
        var lamp = new Pricing.Line("LAMP", new BigDecimal("250.00"), 1, new BigDecimal("18"));
        var quote = Pricing.calculate(List.of(pen, lamp), 10);
        assertEquals(new BigDecimal("259.99"), quote.subtotal());
        assertEquals(new BigDecimal("26.00"), quote.discount());
        assertEquals(new BigDecimal("40.95"), quote.tax());
        assertEquals(new BigDecimal("274.94"), quote.total());
    }
}
