# Stockroom — E-commerce & Inventory Platform

A full-stack Spring Boot application for running a small online shop: a **customer storefront** where people browse, fill a cart and check out, and a **back office** where staff manage the catalogue, stock, supplier purchases, orders and reports. Both sit on one secured REST API.

![Back office overview](docs/screenshots/admin-overview.jpg)

| Storefront | Checkout |
|---|---|
| ![Storefront](docs/screenshots/shop-home.jpg) | ![Checkout](docs/screenshots/shop-checkout.jpg) |

| Reports | Products |
|---|---|
| ![Reports](docs/screenshots/admin-reports.jpg) | ![Products](docs/screenshots/admin-products.jpg) |

## Try it

| | URL | Demo account |
|---|---|---|
| Back office | <http://localhost:8080> | `admin@ecommerce.local` / `Admin123!` |
| Storefront | <http://localhost:8080/shop/> | `anna.nowak@example.com` / `Customer123!` |
| API docs | <http://localhost:8080/swagger-ui.html> | Use the **Authorize** button with a token from `/api/auth/login` |

On first start the app simulates **five months of shop history** through its own services: supplier deliveries, about 370 customer orders, price changes, cancellations and a few products running low. The dashboard and reports have real data from the first minute.

## Features

**Storefront** (`/shop/`)
- Catalogue with category navigation, search, sorting and paging
- Product pages with live availability ("Only a few left", "Sold out")
- Cart kept in the browser, sign-up and sign-in, saved delivery addresses
- Checkout, order confirmation, order history with a delivery tracker, and cancelling a pending order

**Back office** (`/`)
- Overview with 30-day revenue and order trends against the previous 30 days, a 14-day sales chart, low-stock alerts and best sellers
- Orders with status filters, search, sorting and paging; complete or cancel with automatic stock return
- Products with search, filters, sorting, paging, **photo upload** and full **price history**
- Stock levels with reorder gauges, manual adjustments and a complete movement log
- Supplier purchases that add stock
- Category tree with product counts
- Customers with roles and multiple addresses
- **Reports** for any period: revenue by month and category, units sold, top customers
- **CSV export** of products and sales, ready for Excel or Google Sheets

**Under the hood**
- **JWT authentication** with two roles: customers can only see and change their own data, admins manage everything
- Passwords stored as **BCrypt** hashes; login errors never reveal whether an email exists
- **Stock integrity**: every change goes through one service, writes an audit row and uses optimistic locking, so two parallel sales cannot oversell
- Orders keep the price that was valid when they were placed; prices have a full history
- **Soft delete** everywhere, so history stays intact
- **Flyway** migrations own the database schema; Hibernate only validates it
- Uploaded images are checked by their file signature, not just the file name
- Consistent JSON errors (RFC 9457 problem details) with field-level validation messages

## Tech stack

| Layer | Technology |
|---|---|
| Language & framework | Java 21, Spring Boot 4 (Web MVC, Data JPA, Validation, Security) |
| Database | PostgreSQL, Flyway migrations, Hibernate |
| Security | Spring Security OAuth2 Resource Server (JWT, HS256), BCrypt |
| API docs | springdoc-openapi (Swagger UI) |
| Front end | Dependency-free HTML, CSS and JavaScript served by Spring Boot (no build step) |
| Testing | JUnit 5, Mockito, AssertJ, MockMvc integration tests on H2 |
| Delivery | Docker multi-stage build, Docker Compose, GitHub Actions CI |

## Architecture

```
Browser (storefront / back office)
        │  JSON over HTTPS, JWT in the Authorization header
        ▼
Spring Security filter chain ── public: catalogue, login, register
        │                      customer: /api/shop/me/**
        │                      admin:    /api/**
        ▼
Controllers  →  Services (business rules, transactions)  →  Repositories  →  PostgreSQL
 (DTOs)                                                    (Spring Data JPA)    (Flyway)
```

The code is organised by feature:

```
src/main/java/com/araskos/ecommerce
├── auth        # login, registration, current user
├── security    # JWT issuing and validation, access rules
├── shop        # customer-facing API (catalogue, checkout, own orders)
├── category    # category tree
├── product     # products, price history, photo upload, CSV export
├── stock       # quantities and the stock movement log
├── purchase    # supplier purchases (stock in)
├── order       # orders (stock out, cancel, complete)
├── user        # customers and admins
├── address     # delivery addresses
├── report      # sales reports and CSV
├── dashboard   # overview figures
├── file        # image storage
├── common      # base entity (timestamps, soft delete), paging, errors
└── config      # OpenAPI, web config, demo data
```

### Data model

| Table | Purpose |
|---|---|
| `users`, `addresses` | Customers and admins, and their delivery addresses |
| `categories` | Category tree via `parent_category_id` |
| `products`, `product_prices` | Catalogue and every price a product has had |
| `stocks`, `stock_movements` | Quantity on hand per product, and an audit log of every change |
| `buying`, `buying_detail` | Supplier purchases and their lines |
| `orders`, `orders_detail` | Customer orders and their lines |

The full schema with constraints and indexes is in [`V1__initial_schema.sql`](src/main/resources/db/migration/V1__initial_schema.sql). Unique rules (email, SKU, category name) apply only to active rows, so a deleted record does not block re-use.

## Getting started

### Option 1: Docker (nothing else to install)

```bash
docker compose up --build
```

### Option 2: Local Java and PostgreSQL

Requirements: Java 21 and PostgreSQL.

1. Create a database: `createdb -U postgres ecommerce`
2. Give the app your database password, either as `export DB_PASSWORD=...` or in a git-ignored `local.properties` file in the project root:
   ```properties
   spring.datasource.password=your-password
   ```
3. Run: `./mvnw spring-boot:run`

Flyway creates the `stockroom` schema and its tables on the first run.

### Configuration

| Variable | Default | Purpose |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://localhost:5432/ecommerce` | JDBC URL |
| `DB_USERNAME` / `DB_PASSWORD` | `postgres` / empty | Database credentials |
| `JWT_SECRET` | development value | Token signing key, at least 32 characters. **Set it in every real environment.** |
| `UPLOAD_DIR` | `uploads` | Where product photos are stored |
| `DEMO_DATA` | `true` | Load demo history into an empty database |

## API overview

All endpoints are documented and testable in Swagger UI. The main groups:

| Area | Endpoints | Access |
|---|---|---|
| Auth | `POST /api/auth/login`, `POST /api/auth/register`, `GET /api/auth/me` | Public / signed in |
| Shop catalogue | `GET /api/shop/products`, `GET /api/shop/products/{id}`, `GET /api/shop/categories` | Public |
| My account | `GET/POST /api/shop/me/addresses`, `GET/POST /api/shop/me/orders`, `POST /api/shop/me/orders/{id}/cancel` | Customer |
| Catalogue admin | `/api/categories`, `/api/products` (+ `/prices`, `/image`, `/export.csv`) | Admin |
| Inventory | `/api/stock`, `/api/stock/movements`, `/api/stock/adjustments`, `/api/purchases` | Admin |
| Sales | `/api/orders` (+ `/complete`, `/cancel`), `/api/reports/sales`, `/api/reports/sales.csv`, `/api/dashboard` | Admin |
| Users | `/api/users`, `/api/users/{id}/addresses` | Admin |

List endpoints support `page`, `size` and `sort` (for example `?sort=price_desc&page=0&size=20`).

Example: checking out as a customer

```bash
TOKEN=$(curl -s -X POST localhost:8080/api/auth/login -H "Content-Type: application/json" \
  -d '{"email":"anna.nowak@example.com","password":"Customer123!"}' | jq -r .token)

curl -X POST localhost:8080/api/shop/me/orders -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"addressId": 1, "items": [{"productId": 7, "quantity": 1}]}'
```

If there is not enough stock, the API answers `409 Conflict` with a clear message, and nothing is saved.

## Tests

```bash
./mvnw test
```

- **Unit tests** for the stock rules (no negative stock, every change logged) and user creation (password hashing, email normalisation, duplicate checks)
- **Integration tests** that go through the real HTTP layer, security filters and database: role-based access, login failures, validation errors, and a full purchase → checkout → oversell attempt → cancellation flow that checks the stock at every step

The tests use an in-memory H2 database, so they run anywhere, including GitHub Actions on every push.

## Roadmap

- Flutter mobile app for customers on top of the same API
- Payment provider integration (Stripe test mode)
- Email notifications for order status changes
- Testcontainers for integration tests against real PostgreSQL

## Author

**Aras Kos**, IT student at Collegium Da Vinci, Poznań. [LinkedIn](https://www.linkedin.com/in/araskos) · [GitHub](https://github.com/araskos07)
