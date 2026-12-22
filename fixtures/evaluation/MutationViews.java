package io.replayguard.shop;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Deliberately changes the actual HTTP response contract in evaluation builds. */
final class MutationViews {
    private MutationViews() {}

    static Object products(List<ShopService.Product> products) {
        if (!MutationSwitch.active("CATALOG_REORDER")) return products;
        var reversed = new ArrayList<>(products);
        Collections.reverse(reversed);
        return reversed;
    }

    static Object product(ShopService.Product product) {
        if (!MutationSwitch.active("PRODUCT_NAME_NULL")) return product;
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("sku", product.sku());
        fields.put("name", null);
        fields.put("price", product.price());
        fields.put("taxPercent", product.taxPercent());
        fields.put("stock", product.stock());
        return fields;
    }

    static Object cart(ShopService.Cart cart) {
        if (!MutationSwitch.active("NESTED_QUANTITY_STRING")) return cart;
        List<Map<String, Object>> items = new ArrayList<>();
        for (Pricing.Line line : cart.items()) {
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("sku", line.sku());
            fields.put("unitPrice", line.unitPrice());
            fields.put("quantity", Integer.toString(line.quantity()));
            fields.put("taxPercent", line.taxPercent());
            items.add(fields);
        }
        return Map.of("id", cart.id(), "items", items);
    }

    static Object quote(Pricing.Quote quote) {
        if (MutationSwitch.active("SLOW_QUOTE")) {
            try {
                Thread.sleep(700);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Evaluation delay interrupted");
            }
            return quote;
        }

        if (!(MutationSwitch.active("QUOTE_TOTAL_MISSING") || MutationSwitch.active("QUOTE_TOTAL_STRING")
                || MutationSwitch.active("EXTRA_FIELD") || MutationSwitch.active("FIELD_ORDER")
                || MutationSwitch.active("NUMERIC_FORMAT") || MutationSwitch.active("TRACE_FIELD"))) {
            return quote;
        }

        Map<String, Object> fields = new LinkedHashMap<>();
        if (MutationSwitch.active("FIELD_ORDER")) {
            fields.put("total", quote.total());
            fields.put("tax", quote.tax());
            fields.put("discount", quote.discount());
            fields.put("subtotal", quote.subtotal());
            fields.put("currency", quote.currency());
            return fields;
        }
        fields.put("currency", quote.currency());
        fields.put("subtotal", quote.subtotal());
        fields.put("discount", quote.discount());
        fields.put("tax", quote.tax());
        if (!MutationSwitch.active("QUOTE_TOTAL_MISSING")) {
            Object total = MutationSwitch.active("QUOTE_TOTAL_STRING") ? quote.total().toPlainString()
                    : MutationSwitch.active("NUMERIC_FORMAT") ? quote.total().setScale(4) : quote.total();
            fields.put("total", total);
        }
        if (MutationSwitch.active("EXTRA_FIELD")) fields.put("unexpected", true);
        if (MutationSwitch.active("TRACE_FIELD")) fields.put("requestId", UUID.randomUUID().toString());
        return fields;
    }
}
