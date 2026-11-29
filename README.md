# Stockroom — E-commerce & Inventory API

A Spring Boot application for running a small online shop's back office: catalogue, price history, stock, supplier purchases, customer orders and a live dashboard. It ships with a REST API, interactive API docs and a built-in admin panel.

![Overview dashboard](docs/screenshots/overview.jpg)

## Features

- **Categories** as a tree (e.g. Electronics → Smartphones), protected against cycles and against deleting categories that still have products or sub-categories.
- **Products** with unique SKUs, search and category filtering, and a **price history**: every price change is recorded, and orders keep the price that was valid when they were placed.
- **Stock** that is only ever changed through one service. Every change writes an audit row (purchase, sale, cancelled sale, manual adjustment) so the current quantity can always be explained. Optimistic locking prevents two parallel sales from overwriting each other.
- **Purchases** from suppliers increase stock; **orders** decrease it. An order that asks for more than is available is rejected as a whole, and cancelling a pending order puts the items back.
- **Customers** with multiple named delivery addresses (Home, Office…). Emails and phone numbers are unique, and passwords are stored only as BCrypt hashes.
- **Soft delete** everywhere: deleted records keep their history and stay linked to past orders.
- **Consistent errors** in the RFC 9457 problem-details format, with field-level validation messages.
- **Dashboard** with 30-day revenue, stock value, low-stock alerts, best sellers and a 14-day sales chart.

| Stock levels | New order |
|---|---|
| ![Stock levels](docs/screenshots/stock.jpg) | ![New order](docs/screenshots/new-order.jpg) |

## Tech stack

Java 21 · Spring Boot 4 (Web MVC, Data JPA, Validation) · Hibernate · PostgreSQL · Spring Security Crypto (BCrypt) · springdoc-openapi · Lombok · JUnit 5 & Mockito · Vanilla JavaScript admin panel (no build step)

## Architecture

The code is organised by feature, and each feature follows the same layers:

```
controller  →  service  →  repository  →  PostgreSQL
 (HTTP, DTOs)   (business rules,         (Spring Data JPA)
                 transactions)
```

```
src/main/java/com/araskos/ecommerce
├── category     # category tree
├── product      # products and price history
├── stock        # quantities and the stock movement log
├── purchase     # supplier purchases (stock in)
├── order        # customer orders (stock out)
├── user         # customers and admins
├── address      # delivery addresses
├── dashboard    # aggregated figures for the overview page
├── common       # base entity (timestamps, soft delete), exceptions, error handling
└── config       # password encoder, OpenAPI info, demo data
```

Entities are never returned directly: requests and responses use Java records (DTOs), which keeps the API stable and prevents leaking fields such as password hashes.

### Data model

| Table | Purpose |
|---|---|
| `categories` | Category tree via `parent_category_id` |
| `products` | Catalogue, current price, category |
| `product_prices` | Every price a product has had, with the date it became valid |
| `stocks` | Quantity on hand and reorder level per product |
| `stock_movements` | Audit log of every stock change |
| `buying`, `buying_detail` | Supplier purchases and their lines |
| `orders`, `orders_detail` | Customer orders and their lines |
| `users`, `addresses` | Customers/admins and their delivery addresses |

All main tables have `created_datetime`, `updated_datetime` and `deleted_datetime` columns.

## Getting started

**Requirements:** Java 21 and PostgreSQL.

1. Create a database:
   ```bash
   createdb -U postgres ecommerce
   ```
2. Give the app your database password, either as an environment variable:
   ```bash
   export DB_PASSWORD=your-password
   ```
   or in a `local.properties` file in the project root (this file is git-ignored):
   ```properties
   spring.datasource.password=your-password
   ```
3. Run it:
   ```bash
   ./mvnw spring-boot:run
   ```

Then open:

- Admin panel: <http://localhost:8080>
- API docs (Swagger UI): <http://localhost:8080/swagger-ui.html>

On first start with an empty database, the app loads demo data (categories, 12 products, suppliers, customers and a few weeks of orders) through the regular services, so stock movements and price history are real. Turn this off with `app.demo-data.enabled=false`.

## API overview

| Method | Endpoint | Description |
|---|---|---|
| GET | `/api/dashboard` | Figures for the overview page |
| GET, POST | `/api/categories` | List / create categories |
| GET, PUT, DELETE | `/api/categories/{id}` | Read / update / delete a category |
| GET, POST | `/api/products?search=&categoryId=` | Search / create products |
| GET, PUT, DELETE | `/api/products/{id}` | Read / update / delete a product |
| GET | `/api/products/{id}/prices` | Price history |
| GET | `/api/stock` | Stock levels with value |
| GET | `/api/stock/movements?productId=` | Stock change log |
| POST | `/api/stock/adjustments` | Manual stock correction |
| GET, POST | `/api/purchases` | List / record supplier purchases |
| GET, POST | `/api/orders?status=` | List / create orders |
| POST | `/api/orders/{id}/complete` | Complete a pending order |
| POST | `/api/orders/{id}/cancel` | Cancel a pending order and restore stock |
| GET, POST | `/api/users?role=` | List / create users |
| GET, PUT, DELETE | `/api/users/{id}` | Read / update / delete a user |
| GET, POST | `/api/users/{id}/addresses` | List / add addresses |

Example: creating an order

```bash
curl -X POST http://localhost:8080/api/orders \
  -H "Content-Type: application/json" \
  -d '{"customerId": 2, "addressId": 1, "items": [{"productId": 5, "quantity": 1}]}'
```

If there is not enough stock, the API answers `409 Conflict`:

```json
{ "status": 409, "title": "Conflict", "detail": "Not enough stock for 'AeroBook 16 Pro Laptop': available 9, requested 999" }
```

## Tests

```bash
./mvnw test
```

Unit tests cover the stock rules (no negative stock, movement logging) and user creation (password hashing, email normalisation, duplicate checks).

## Roadmap

- Authentication with JWT and role-based access (admin vs. customer)
- Flutter mobile app for customers on top of the same API
- Flyway database migrations and Docker Compose setup
- Integration tests with Testcontainers

## Author

**Aras Kos** · IT student at Collegium Da Vinci, Poznań · [LinkedIn](https://www.linkedin.com/in/araskos) · [GitHub](https://github.com/araskos07)
