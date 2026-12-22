package io.replayguard.shop;

import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Included only in the disposable evaluation candidate JAR. */
@RestController
public class MutationSwitch {
    private static final Set<String> CASES = Set.of(
            "CLEAN", "DISCOUNT_REDUCED", "DISCOUNT_DOUBLED", "QUANTITY_IGNORED",
            "TAX_REMOVED", "TAX_BEFORE_DISCOUNT", "TAX_DOUBLED", "TOTAL_ADDS_DISCOUNT",
            "TOTAL_OMITS_TAX", "ROUND_DOWN", "CURRENCY_CHANGED", "STOCK_PLUS_ONE",
            "PRICE_PLUS_TEN", "CATALOG_OMITS_PEN", "CART_EMPTY_LINES", "UNKNOWN_COUPON_ACCEPTED",
            "INVALID_COUPON_STATUS", "MISSING_STATUS_500", "VALIDATION_STATUS_422",
            "QUOTE_TOTAL_MISSING", "QUOTE_TOTAL_STRING", "PRODUCT_NAME_NULL", "EXTRA_FIELD",
            "NESTED_QUANTITY_STRING", "SLOW_QUOTE", "FIELD_ORDER", "NUMERIC_FORMAT",
            "TRACE_FIELD", "CATALOG_REORDER");
    private static volatile String selected = "CLEAN";

    static boolean active(String name) {
        return selected.equals(name);
    }

    @PostMapping("/__evaluation/mutations/{name}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void select(@PathVariable String name) {
        if (!CASES.contains(name)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        selected = name;
    }
}
