INSERT INTO product (sku, name, price, tax_percent, stock) VALUES
    ('BOOK', 'Sample workbook', 1000.00, 0.00, 10),
    ('LAMP', 'Sample desk lamp', 250.00, 18.00, 3),
    ('PEN', 'Sample pen', 9.99, 5.00, 40);
INSERT INTO coupon (code, discount_percent, active) VALUES
    ('SAVE10', 10, TRUE), ('RETIRED', 15, FALSE);
INSERT INTO cart (id) VALUES (1);
INSERT INTO cart_item (cart_id, sku, quantity) VALUES (1, 'BOOK', 1);
