package io.replayguard.shop;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
public class ShopController {
    public record CartId(long id) {}
    public record Terms(@NotNull @Positive Long cartId,
                        @Pattern(regexp = "[A-Za-z0-9_-]{1,32}") String coupon) {}
    public record Item(@NotNull @Min(0) @Max(100) Integer quantity) {}
    private final ShopService shop;

    public ShopController(ShopService shop) {
        this.shop = shop;
    }

    @GetMapping("/products")
    public List<ShopService.Product> products() {
        return shop.products();
    }

    @GetMapping("/products/{sku}")
    public ShopService.Product product(@PathVariable String sku) {
        return shop.product(sku);
    }

    @PostMapping("/carts")
    @ResponseStatus(HttpStatus.CREATED)
    public CartId createCart() {
        return new CartId(shop.createCart());
    }

    @GetMapping("/carts/{id}")
    public ShopService.Cart cart(@PathVariable long id) {
        return shop.cart(id);
    }

    @PutMapping("/carts/{id}/items/{sku}")
    public ShopService.Cart setItem(@PathVariable long id, @PathVariable String sku, @Valid @RequestBody Item item) {
        return shop.setItem(id, sku, item.quantity());
    }

    @PostMapping("/cart/price")
    public Pricing.Quote quote(@Valid @RequestBody Terms terms) {
        return shop.quote(terms.cartId(), terms.coupon());
    }

    @PostMapping("/orders")
    public ShopService.Order checkout(@Valid @RequestBody Terms terms) {
        return shop.checkout(terms.cartId(), terms.coupon());
    }

    @GetMapping("/orders/{id}")
    public ShopService.Order order(@PathVariable long id) {
        return shop.order(id);
    }
}
