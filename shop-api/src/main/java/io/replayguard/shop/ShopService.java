package io.replayguard.shop;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ShopService {
    public record Product(String sku, String name, BigDecimal price, BigDecimal taxPercent, int stock) {}
    public record Cart(long id, List<Pricing.Line> items) {}
    public record Order(long id, long cartId, String couponCode, Pricing.Quote quote) {}
    private final JdbcClient db;

    public ShopService(JdbcClient db) {
        this.db = db;
    }

    public List<Product> products() {
        return db.sql("SELECT sku, name, price, tax_percent, stock FROM product ORDER BY sku")
                .query(Product.class).list();
    }

    public Product product(String sku) {
        return db.sql("SELECT sku, name, price, tax_percent, stock FROM product WHERE sku = ?")
                .param(sku).query(Product.class).optional().orElseThrow(() -> missing("Unknown SKU"));
    }

    public long createCart() {
        return db.sql("INSERT INTO cart DEFAULT VALUES RETURNING id").query(Long.class).single();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Cart cart(long id) {
        requireCart(id, false);
        return new Cart(id, lines(id));
    }

    @Transactional
    public Cart setItem(long id, String sku, int quantity) {
        requireCart(id, true);
        if (existingOrder(id) != null) {
            throw conflict("Cart already checked out");
        }
        Product product = product(sku);
        if (quantity > product.stock()) {
            throw conflict("Insufficient stock");
        }
        if (quantity == 0) {
            db.sql("DELETE FROM cart_item WHERE cart_id = ? AND sku = ?").params(id, sku).update();
        } else {
            db.sql("""
                    INSERT INTO cart_item (cart_id, sku, quantity) VALUES (?, ?, ?)
                    ON CONFLICT (cart_id, sku) DO UPDATE SET quantity = excluded.quantity
                    """).params(id, sku, quantity).update();
        }
        return new Cart(id, lines(id));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Pricing.Quote quote(long cartId, String coupon) {
        requireCart(cartId, false);
        return price(lines(cartId), normalized(coupon));
    }

    @Transactional
    public Order checkout(long cartId, String coupon) {
        requireCart(cartId, true);
        String code = normalized(coupon);
        Long previous = existingOrder(cartId);
        if (previous != null) {
            Order order = order(previous);
            if (!Objects.equals(order.couponCode(), code)) {
                throw conflict("Cart already checked out with different terms");
            }
            return order;
        }
        List<Pricing.Line> lines = lines(cartId);
        Pricing.Quote quote = price(lines, code);
        // All checkouts acquire inventory locks in SKU order.
        for (Pricing.Line line : lines) {
            int changed = db.sql("UPDATE product SET stock = stock - ? WHERE sku = ? AND stock >= ?")
                    .params(line.quantity(), line.sku(), line.quantity()).update();
            if (changed != 1) {
                throw conflict("Insufficient stock");
            }
        }
        long orderId = db.sql("""
                INSERT INTO shop_order (cart_id, coupon_code, subtotal, discount, tax, total)
                VALUES (:cart, :code, :subtotal, :discount, :tax, :total) RETURNING id
                """).param("cart", cartId).param("code", code, java.sql.Types.VARCHAR)
                .param("subtotal", quote.subtotal()).param("discount", quote.discount())
                .param("tax", quote.tax()).param("total", quote.total())
                .query(Long.class).single();
        return new Order(orderId, cartId, code, quote);
    }

    public Order order(long id) {
        return db.sql("SELECT * FROM shop_order WHERE id = ?").param(id)
                .query((rs, row) -> new Order(rs.getLong("id"), rs.getLong("cart_id"),
                        rs.getString("coupon_code"), new Pricing.Quote("INR", rs.getBigDecimal("subtotal"),
                        rs.getBigDecimal("discount"), rs.getBigDecimal("tax"), rs.getBigDecimal("total"))))
                .optional().orElseThrow(() -> missing("Unknown order"));
    }

    private void requireCart(long id, boolean lock) {
        String sql = lock ? "SELECT id FROM cart WHERE id = ? FOR UPDATE" : "SELECT id FROM cart WHERE id = ?";
        db.sql(sql).param(id).query(Long.class).optional().orElseThrow(() -> missing("Unknown cart"));
    }

    private Long existingOrder(long id) {
        return db.sql("SELECT id FROM shop_order WHERE cart_id = ?").param(id).query(Long.class)
                .optional().orElse(null);
    }

    private List<Pricing.Line> lines(long id) {
        return db.sql("""
                SELECT i.sku, p.price AS unit_price, i.quantity, p.tax_percent
                FROM cart_item i JOIN product p ON p.sku = i.sku
                WHERE i.cart_id = ? ORDER BY i.sku
                """).param(id).query(Pricing.Line.class).list();
    }

    private Pricing.Quote price(List<Pricing.Line> lines, String coupon) {
        if (lines.isEmpty()) {
            throw conflict("Cart is empty");
        }
        int percent = coupon == null ? 0 : db.sql("SELECT discount_percent FROM coupon WHERE code = ? AND active")
                .param(coupon).query(Integer.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Invalid coupon"));
        return Pricing.calculate(lines, percent);
    }

    private static String normalized(String coupon) {
        return coupon == null ? null : coupon.toUpperCase(Locale.ROOT);
    }

    private static ResponseStatusException missing(String reason) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, reason);
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }
}
