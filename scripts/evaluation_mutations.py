"""Create one disposable candidate build containing independently selected test mutations."""
from pathlib import Path
import shutil

from run_regression import ROOT

SHOP = Path("shop-api/src/main/java/io/replayguard/shop")

# Expected differences are ground truth for each deliberately introduced mutation.
# Empty JSON pointer represents the complete response.
CASES = [
    ("DISCOUNT_REDUCED", "/cart/price", "VALUE_CHANGED", "/discount"),
    ("DISCOUNT_DOUBLED", "/cart/price", "VALUE_CHANGED", "/discount"),
    ("QUANTITY_IGNORED", "/cart/price", "VALUE_CHANGED", "/subtotal"),
    ("TAX_REMOVED", "/cart/price", "VALUE_CHANGED", "/tax"),
    ("TAX_BEFORE_DISCOUNT", "/cart/price", "VALUE_CHANGED", "/tax"),
    ("TAX_DOUBLED", "/cart/price", "VALUE_CHANGED", "/tax"),
    ("TOTAL_ADDS_DISCOUNT", "/cart/price", "VALUE_CHANGED", "/total"),
    ("TOTAL_OMITS_TAX", "/cart/price", "VALUE_CHANGED", "/total"),
    ("ROUND_DOWN", "/cart/price", "VALUE_CHANGED", "/tax"),
    ("CURRENCY_CHANGED", "/cart/price", "VALUE_CHANGED", "/currency"),
    ("STOCK_PLUS_ONE", "/products/BOOK", "VALUE_CHANGED", "/stock"),
    ("PRICE_PLUS_TEN", "/products/BOOK", "VALUE_CHANGED", "/price"),
    ("CATALOG_OMITS_PEN", "/products", "UNORDERED_ARRAY_CHANGED", ""),
    ("CART_EMPTY_LINES", "/carts/1", "ARRAY_ITEM_REMOVED", "/items/0"),
    ("UNKNOWN_COUPON_ACCEPTED", "/cart/price", "STATUS_CHANGED", "@status"),
    ("INVALID_COUPON_STATUS", "/cart/price", "STATUS_CHANGED", "@status"),
    ("MISSING_STATUS_500", "/products/MISSING", "STATUS_CHANGED", "@status"),
    ("VALIDATION_STATUS_422", "/cart/price", "STATUS_CHANGED", "@status"),
    ("QUOTE_TOTAL_MISSING", "/cart/price", "FIELD_REMOVED", "/total"),
    ("QUOTE_TOTAL_STRING", "/cart/price", "TYPE_CHANGED", "/total"),
    ("PRODUCT_NAME_NULL", "/products/BOOK", "TYPE_CHANGED", "/name"),
    ("EXTRA_FIELD", "/cart/price", "FIELD_ADDED", "/unexpected"),
    ("NESTED_QUANTITY_STRING", "/carts/1", "TYPE_CHANGED", "/items/0/quantity"),
    ("SLOW_QUOTE", "/cart/price", "LATENCY_REGRESSION", "@durationMs"),
]
CONTROLS = ["CLEAN", "FIELD_ORDER", "NUMERIC_FORMAT", "TRACE_FIELD", "CATALOG_REORDER"]


def replace(text: str, old: str, new: str) -> str:
    if text.count(old) != 1:
        raise RuntimeError(f"Mutation source anchor missing or ambiguous: {old}")
    return text.replace(old, new)


def patch(path: Path, edits: list[tuple[str, str]]) -> None:
    text = path.read_text(encoding="utf-8")
    for old, new in edits:
        text = replace(text, old, new)
    path.write_text(text, encoding="utf-8")


def inject(source: Path) -> None:
    shop = source / SHOP
    for name in ("MutationSwitch.java", "MutationViews.java"):
        shutil.copy2(ROOT / "fixtures" / "evaluation" / name, shop / name)
    patch(shop / "Pricing.java", [
        ("BigDecimal.valueOf(line.quantity())", 'BigDecimal.valueOf(MutationSwitch.active("QUANTITY_IGNORED") ? 1 : line.quantity())'),
        ("BigDecimal saving = percentOf(gross, BigDecimal.valueOf(discountPercent));",
         '''int rate = discountPercent;
            if (MutationSwitch.active("DISCOUNT_REDUCED")) rate /= 10;
            if (MutationSwitch.active("DISCOUNT_DOUBLED")) rate *= 2;
            BigDecimal saving = percentOf(gross, BigDecimal.valueOf(rate));'''),
        ("tax = tax.add(percentOf(gross.subtract(saving), line.taxPercent()));",
         '''BigDecimal taxable = MutationSwitch.active("TAX_BEFORE_DISCOUNT") ? gross : gross.subtract(saving);
            BigDecimal taxRate = line.taxPercent();
            if (MutationSwitch.active("TAX_REMOVED")) taxRate = BigDecimal.ZERO;
            if (MutationSwitch.active("TAX_DOUBLED")) taxRate = taxRate.multiply(BigDecimal.valueOf(2));
            tax = tax.add(percentOf(taxable, taxRate));'''),
        ('return new Quote("INR", subtotal, discount, tax, subtotal.subtract(discount).add(tax));',
         '''BigDecimal total = subtotal.subtract(discount).add(tax);
        if (MutationSwitch.active("TOTAL_ADDS_DISCOUNT")) total = subtotal.add(discount).add(tax);
        if (MutationSwitch.active("TOTAL_OMITS_TAX")) total = subtotal.subtract(discount);
        return new Quote(MutationSwitch.active("CURRENCY_CHANGED") ? "USD" : "INR", subtotal, discount, tax, total);'''),
        ("setScale(2, RoundingMode.HALF_UP)", 'setScale(2, MutationSwitch.active("ROUND_DOWN") ? RoundingMode.DOWN : RoundingMode.HALF_UP)'),
    ])
    patch(shop / "ShopService.java", [
        ('return db.sql("SELECT sku, name, price, tax_percent, stock FROM product ORDER BY sku")',
         '''String sql = "SELECT sku, name, price, tax_percent, stock FROM product";
        if (MutationSwitch.active("CATALOG_OMITS_PEN")) sql += " WHERE sku <> 'PEN'";
        return db.sql(sql + " ORDER BY sku")'''),
        ('''return db.sql("SELECT sku, name, price, tax_percent, stock FROM product WHERE sku = ?")
                .param(sku).query(Product.class).optional().orElseThrow(() -> missing("Unknown SKU"));''',
         '''Product p = db.sql("SELECT sku, name, price, tax_percent, stock FROM product WHERE sku = ?")
                .param(sku).query(Product.class).optional().orElseThrow(() -> missing("Unknown SKU"));
        if (MutationSwitch.active("STOCK_PLUS_ONE")) return new Product(p.sku(), p.name(), p.price(), p.taxPercent(), p.stock()+1);
        if (MutationSwitch.active("PRICE_PLUS_TEN")) return new Product(p.sku(), p.name(), p.price().add(BigDecimal.TEN), p.taxPercent(), p.stock());
        return p;'''),
        ('''requireCart(id, false);
        return new Cart(id, lines(id));''',
         '''requireCart(id, false);
        return new Cart(id, MutationSwitch.active("CART_EMPTY_LINES") ? List.of() : lines(id));'''),
        ('.orElseThrow(() -> new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Invalid coupon"));',
         '''.orElseGet(() -> {
                    if (MutationSwitch.active("UNKNOWN_COUPON_ACCEPTED")) return 0;
                    throw new ResponseStatusException(MutationSwitch.active("INVALID_COUPON_STATUS")
                            ? HttpStatus.BAD_REQUEST : HttpStatus.UNPROCESSABLE_ENTITY, "Invalid coupon");
                });'''),
        ('return new ResponseStatusException(HttpStatus.NOT_FOUND, reason);',
         'return new ResponseStatusException(MutationSwitch.active("MISSING_STATUS_500") ? HttpStatus.INTERNAL_SERVER_ERROR : HttpStatus.NOT_FOUND, reason);'),
    ])
    patch(shop / "ShopController.java", [
        ('public List<ShopService.Product> products() {\n        return shop.products();',
         'public Object products() {\n        return MutationViews.products(shop.products());'),
        ('public ShopService.Product product(@PathVariable String sku) {\n        return shop.product(sku);',
         'public Object product(@PathVariable String sku) {\n        return MutationViews.product(shop.product(sku));'),
        ('public ShopService.Cart cart(@PathVariable long id) {\n        return shop.cart(id);',
         'public Object cart(@PathVariable long id) {\n        return MutationViews.cart(shop.cart(id));'),
        ('public Pricing.Quote quote(@Valid @RequestBody Terms terms) {\n        return shop.quote(terms.cartId(), terms.coupon());',
         'public Object quote(@Valid @RequestBody Terms terms) {\n        return MutationViews.quote(shop.quote(terms.cartId(), terms.coupon()));'),
    ])
    patch(shop / "ShopErrors.java", [
        ('return ResponseEntity.badRequest().body(new ErrorBody(400, "Invalid request"));',
         '''int status = MutationSwitch.active("VALIDATION_STATUS_422") ? 422 : 400;
        return ResponseEntity.status(status).body(new ErrorBody(status, "Invalid request"));'''),
    ])
