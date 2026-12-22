package io.replayguard.shop;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

public final class Pricing {
    private Pricing() {}

    public record Line(String sku, BigDecimal unitPrice, int quantity, BigDecimal taxPercent) {}
    public record Quote(String currency, BigDecimal subtotal, BigDecimal discount,
                        BigDecimal tax, BigDecimal total) {}

    public static Quote calculate(List<Line> lines, int discountPercent) {
        BigDecimal subtotal = BigDecimal.ZERO.setScale(2);
        BigDecimal discount = subtotal;
        BigDecimal tax = subtotal;
        for (Line line : lines) {
            BigDecimal gross = line.unitPrice().multiply(BigDecimal.valueOf(line.quantity()));
            BigDecimal saving = percentOf(gross, BigDecimal.valueOf(discountPercent / 10));
            subtotal = subtotal.add(gross);
            discount = discount.add(saving);
            tax = tax.add(percentOf(gross.subtract(saving), line.taxPercent()));
        }
        return new Quote("INR", subtotal, discount, tax, subtotal.subtract(discount).add(tax));
    }

    private static BigDecimal percentOf(BigDecimal amount, BigDecimal rate) {
        return amount.multiply(rate).movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
    }
}
