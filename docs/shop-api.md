# Shop API

The synthetic catalog contains a workbook (INR 1,000, tax exempt), lamp (INR 250, 18% fixture tax) and pen (INR 9.99, 5% fixture tax). Each fresh database has cart 1 with one workbook. SAVE10 takes 10% off each line. RETIRED is inactive. Calculate each line's discount to two decimals, then calculate tax on its discounted amount and round half up. These are fixture tax rates.

| Method and path | Body or result |
| --- | --- |
| GET /products | Catalog sorted by SKU |
| GET /products/{sku} | Product and available stock |
| POST /carts | Creates an empty cart, HTTP 201 with its id |
| GET /carts/{id} | Cart with lines sorted by SKU |
| PUT /carts/{id}/items/{sku} | JSON quantity from 0 to 100. Zero removes the item. |
| POST /cart/price | JSON cartId and optional coupon. Returns a side-effect-free quote. |
| POST /orders | JSON cartId and optional coupon. Returns a stored order, HTTP 200 on creation or equivalent retry. |
| GET /orders/{id} | Stored order and its original totals |

Example request to POST /cart/price on a fresh database:

```json
{"cartId":1,"coupon":"SAVE10"}
```

Expected response (numeric formatting may vary):

```json
{"currency":"INR","subtotal":1000.00,"discount":100.00,"tax":0.00,"total":900.00}
```

The checkout transaction locks the cart, decrements available inventory in SKU order and writes the order. A stock conflict rolls back the entire checkout. The database enforces one order per cart. A retry with the same terms returns the saved result. Changing the terms after checkout returns HTTP 409. Item edits and checkout are outside the planned replay allowlist.

## Windows verification

Run from the repository root:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify-stage2.ps1
```

This creates a fresh, private Compose network with a temporary PostgreSQL database. No database port is published. Flyway runs the schema and seed migrations in version order. Maven builds the shop on JDK 21, runs its startup and pricing tests, and uses real HTTP and PostgreSQL for the checkout, rollback and concurrent retry checks. The script removes the temporary containers afterwards. It shares the Stage 1 dependency cache. Check shop-api/target/surefire-reports for individual test results.

To run the shop with a persistent development database, create an empty PostgreSQL database owned by the app user and set SHOP_DB_URL, SHOP_DB_USER and SHOP_DB_PASSWORD in the local process environment. Execute the built shop JAR using Java 21. Flyway applies pending migrations once per database. Use synthetic databases only.
