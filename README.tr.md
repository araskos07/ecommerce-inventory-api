<p align="center"><img src="docs/logo.svg" alt="Depotly" width="320"></p>

# Depotly — Stok ve Satış Yönetim Paneli

[English](README.md) · [Türkçe](README.tr.md)

[![CI](https://github.com/araskos07/ecommerce-inventory-api/actions/workflows/ci.yml/badge.svg)](https://github.com/araskos07/ecommerce-inventory-api/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-orange)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-Flyway-336791)
![Languages](https://img.shields.io/badge/UI-EN%20%C2%B7%20PL%20%C2%B7%20TR%20%C2%B7%20DE%20%C2%B7%20ES-blue)
[![Live demo](https://img.shields.io/badge/Live%20demo-depotly.onrender.com-3fb6bb)](https://depotly.onrender.com)

**Canlı demo: [depotly.onrender.com](https://depotly.onrender.com)** — giriş sayfasında bir rol seçmeniz yeterli, kayıt gerekmez. Ücretsiz planda çalıştığı için bir süre kullanılmadıktan sonraki ilk ziyarette uygulamanın uyanması yaklaşık bir dakika sürebilir.

Küçük bir mağazanın arka ofisini yönetmek için geliştirilmiş, uçtan uca bir Spring Boot uygulaması: katalog, stok, tedarikçi alımları, siparişler, müşteriler ve raporlar. Çalışanlar farklı yetkilere sahip **dört rolde** çalışır, riskli işlemler bir **onay zincirinden** geçer ve veriyi değiştiren her işlem, sahibin ayrı bir **sahip konsolunda** incelediği **denetim kaydına** yazılır.

Arayüz **İngilizce, Lehçe, Türkçe, Almanca ve İspanyolca** dillerinde, açık ve koyu temayla sunulur ve telefonda da çalışır.

![Genel bakış](docs/screenshots/tr/overview.jpg)

Diğer ekran görüntüleri: [satış](#satış), [envanter](#envanter), [onaylar ve sahip konsolu](#onaylar-ve-sahip-konsolu), [diller ve telefon](#telefonda).

## Deneyin

[Canlı demoyu](https://depotly.onrender.com) açın ya da uygulamayı kendiniz başlatın (bkz. [Başlarken](#başlarken)) ve <http://localhost:8080> adresini açın. Giriş sayfası demo ekibini listeler; formu doldurmak için bir role tıklayın. Canlı demoda dört demo hesabı korumalıdır; şifreleri ve rolleri değiştirilemez ve yalnızca şifreyle giriş yaparlar. Bunların dışındaki her sahip hesabı iki adımlı girişi kurmak zorundadır.

| Rol | E-posta | Şifre | Neler yapabilir |
|---|---|---|---|
| Sahip | `admin@ecommerce.local` | `Admin123!` | Her şey, ayrıca sahip konsolu |
| Müdür | `manager@ecommerce.local` | `Manager123!` | Yönetim panelindeki her şey, onaylara karar verir |
| Depo | `warehouse@ecommerce.local` | `Warehouse123!` | Stok, satın almalar, sipariş gönderimi |
| Satış | `sales@ecommerce.local` | `Sales123!` | Siparişler ve müşteriler |

İlk açılışta uygulama, kendi servisleri üzerinden **beş aylık bir mağaza geçmişi** oluşturur: tedarikçi teslimatları, yaklaşık 370 sipariş, fiyat değişiklikleri ve iptaller. Ardından demo ekibi birkaç günlük iş yapar; böylece onay kutusu ve denetim kaydı boş kalmaz.

## Özellikler

**Roller ve onay zinciri**
- Üç kademe: **Sahip** › **Müdür** › **Personel** (Depo veya Satış). Her rol, `STOCK_ADJUST` veya `APPROVALS_DECIDE` gibi yetkilerden oluşan bir kümedir; uç noktalar yetkileri `@PreAuthorize` ile denetler, arayüz de yalnızca giriş yapan kişinin kullanabileceği şeyleri gösterir
- Belirli bir tutarın üzerindeki satın almalar, belirli bir adedin üzerindeki stok düzeltmeleri ve personelin yaptığı sipariş iptalleri hemen gerçekleşmez, **onay talebine** dönüşür
- Limitler **24 saatlik toplamlara** da uygulanır: bir personelin son 24 saatte aynı üründe yaptığı düzeltmeler ve aynı tedarikçiden (büyük/küçük harf, boşluk, noktalama ve benzer görünen harfler yok sayılır) yaptığı alımlar, bekleyen talepler dahil yeni işleme eklenir; böylece büyük bir düzeltme ya da teslimat küçük parçalara bölünerek onaydan kaçırılamaz. Talep özeti, onayı toplamın tetiklediğini belirtir; sahip bu kuralı kapatabilir ([ADR 0009](docs/adr/0009-cumulative-approval-thresholds.md))
- Bir müdür ya da sahip, talebi bir notla onaylar veya reddeder. Onay, işlemi aynı transaction içinde gerçekleştirir (mallar stoğa girer, düzeltme uygulanır, sipariş iptal edilip stoğu geri alınır); ret hiçbir şeyi değiştirmez
- **Dört göz ilkesi**: kimse kendi talebine karar veremez ve bir talep yalnızca bir kez karara bağlanabilir. Aynı anda tıklayan iki müdür, iyimser kilitleme (`@Version`) ile yakalanır; ikincisi anlaşılır bir 409 yanıtı alır
- Bekleyen bir iptal talebi olan sipariş, bir müdür karar verene kadar gönderilemez
- Sahip, limitleri onay kuralları sayfasında belirler; her değişiklik eski ve yeni değerleriyle denetim kaydına yazılır

**Sahip konsolu**
- Ekibe, bekleyen kararlara, son etkinliklere ve kimin ne zaman giriş yaptığına genel bakış
- Ekip ve roller: komuta zinciri, kişi ekleme, rol değiştirme, şifre sıfırlama, hesapları devre dışı bırakma ve bir yetki matrisi. Mağazada her zaman en az bir sahip kalır, kimse kendini düşüremez veya devre dışı bırakamaz
- Her girişin ve her değişikliğin tutulduğu, alana göre filtrelenebilen ve aranabilen denetim kaydı
- **Güvenlik sayfası**: şu anda kimin aktif olduğu, IP adresiyle birlikte oturum açık her cihaz, başarısız denemeler dahil tüm giriş geçmişi, şu anda engelli adresler ve herhangi bir oturumu sonlandırma yetkisi

**Yönetim paneli**
- 30 günlük gelir ve sipariş eğilimleri, 14 günlük satış grafiği, düşük stok uyarıları ve en çok satanlarla genel bakış
- Durum filtreleri, arama, sıralama ve sayfalama ile siparişler; stoğun otomatik iadesiyle gönderme veya iptal etme
- Fotoğraf yüklemeli ve tam fiyat geçmişli ürünler; kategori ağacı
- Yeniden sipariş göstergeleriyle stok seviyeleri, düzeltmeler ve eksiksiz hareket geçmişi
- Durumlarıyla (teslim alındı, onay bekliyor, reddedildi) tedarikçi alımları
- Siparişlerin, ürünlerin, müşterilerin, satın almaların, raporların ve denetim kaydının CSV dışa aktarımı
- Birden fazla adresli müşteriler; liste her müşterinin siparişlerini, toplam harcamasını ve son siparişini gösterir
- Herhangi bir dönem için raporlar: aylara ve kategorilere göre gelir, satılan adet, en iyi müşteriler; CSV dışa aktarımı
- Üst çubukta **genel arama** (<kbd>/</kbd> veya <kbd>Ctrl K</kbd>, Mac'te <kbd>⌘K</kbd>): sunucudan siparişler, ürünler ve müşteriler, ayrıca sayfalar ve işlemler; sonuçlar role göre süzülür
- **Bildirimler**: karar verenler yeni taleplerden, talep edenler kararlardan haberdar olur
- **Raf haritası**: deponun kuşbakışı görünümü; her kategori için bir koridor, her göz stok seviyesine göre dolu
- Tek adımda yeniden sipariş: azalan ürünleri seçin (ya da genel bakıştaki "Hepsini sipariş et"e tıklayın), yeniden sipariş seviyesinin üç katına kadar önceden doldurulmuş bir satın alma oluşsun
- Anlık satır toplamları ve stok aşımı uyarılarıyla aranabilir ürün seçici; toplu "gönderildi olarak işaretle"
- Müşteri geçmişi (toplam harcama, ortalama sipariş, tüm siparişler), ürün stok ve fiyat geçmişi, yazdırılabilir sevk irsaliyeleri
- Kaydedilmemiş değişiklikler asla sessizce kaybolmaz; <kbd>Ctrl Enter</kbd> (Mac'te <kbd>⌘ Enter</kbd>) kaydeder, <kbd>?</kbd> tüm klavye kısayollarını listeler
- Kendi şifrenizi değiştirebileceğiniz, doğrulama uygulamasıyla iki adımlı girişi açabileceğiniz ve oturum açık cihazlarınızı görebileceğiniz ("diğer cihazlardan çıkış yap") Hesabım sayfası; açık ve koyu tema
- **Telefona hazır**: listeler kartlara dönüşür, paneller tam ekran açılır ve uygulama yerel bir uygulama gibi ana ekrana eklenebilir
- **Beş dil**: İngilizce, Lehçe, Türkçe, Almanca ve İspanyolca. Üst çubuktaki veya giriş sayfasındaki dünya düğmesinden seçilir, tarayıcıda hatırlanır ve varsayılan olarak tarayıcının dilini kullanır. Tarihler, para birimi ve sayılar yerel ayarlara uyar, çoğul biçimler her dilde doğrudur (Lehçede üç tane vardır) ve hatalar ile onay özetleri gibi sunucu mesajları da çevrilir

**Arka planda**
- **Sunucu tarafı oturumlarla kısa ömürlü token'lar**: yalnızca sayfanın belleğinde tutulan 15 dakikalık bir erişim token'ı, HttpOnly ve SameSite=Strict bir çerezdeki dönen yenileme token'ıyla yenilenir; iki kez kullanılan bir yenileme token'ı oturumun tamamını sonlandırır. Her token, her istekte kişinin güncel rolüyle birlikte denetlenen bir oturum kimliği taşır; bu yüzden çıkış yapmak, şifre değiştirmek veya sıfırlamak, hesabın devre dışı bırakılması ya da sahibin bir oturumu sonlandırması hemen etkili olur ([ADR 0010](docs/adr/0010-token-transport-two-step-sign-in-and-reset-links.md))
- **İki adımlı giriş**: sahipler bir doğrulama uygulaması (TOTP, RFC 6238) kullanmak zorundadır ve tek kullanımlık on kurtarma kodu alır; müdürler isterse açabilir. Kodlar şifreler gibi sınırlandırılır ve tekrar kullanılamaz. Sahip, telefonunu kaybeden bir çalışanın iki adımlı girişini sıfırlayabilir
- **Şifre sıfırlama bağlantıları**: sahip, bir saat geçerli ve tek kullanımlık bir bağlantı oluşturup çalışana iletir; yeni şifreyi çalışan kendisi seçer, böylece başka kimse bilmez
- **Varsayılan olarak güçlendirilmiş**: güç politikasına sahip BCrypt şifreler, e-posta ve IP adresi başına giriş kilidi, IP başına istek sınırı, Content Security Policy ve diğer güvenlik başlıkları, yanıtlarda stack trace yok. Ayrıntılar [SECURITY.md](SECURITY.md) dosyasında
- **Takip edilebilir günlük kayıtları**: her istek bir kimlik alır (`X-Request-Id` olarak döner); bu kimlik, kullanıcı kimliğiyle birlikte her günlük satırında yer alır, ayrıca her API çağrısı için bir erişim satırı yazılır; tek bir ortam değişkeniyle log platformları için JSON günlükler
- Üretime hazır kurulum: sağlık denetimli Docker imajı, ortam değişkenlerinden yapılandırma, tek tıkla Render blueprint'i, gzip ve demo hesaplarını koruyan herkese açık demo modu; Dependabot ve CodeQL bağımlılıkları ve kodu izler
- **Stok bütünlüğü**: her değişiklik tek bir servisten geçer, bir hareket satırı yazar ve iyimser kilitleme kullanır; böylece aynı anda yapılan iki satış stoktan fazlasını satamaz
- Siparişler, verildikleri andaki fiyatı korur
- Her yerde **soft delete**, böylece geçmiş bozulmadan kalır
- Şema **Flyway** migration'larına aittir (`V1` ilk şema, `V2` roller, onaylar, denetim, ayarlar, `V3` bildirimler, `V4` karar kilitleme ve bildirim türleri, `V5` oturumlar ve giriş geçmişi); Hibernate yalnızca doğrular
- Alan düzeyinde doğrulama mesajlarıyla tutarlı JSON hataları (RFC 9457 problem details)

## Ekran görüntüleri

Tüm ekran görüntüleri, demo verisiyle yapılmış temiz bir kurulumdan bir betikle alınmıştır ([Ekran görüntülerini yeniden oluşturma](#ekran-görüntülerini-yeniden-oluşturma)). Her biri tam boyutlu görsele bağlanır.

### Satış

| | |
|---|---|
| ![Filtreleme, sıralama ve toplu gönderimle siparişler](docs/screenshots/tr/orders.jpg)<br>**Filtreleme, sıralama ve toplu gönderimle siparişler** | ![İlerleme durumu ve yazdırılabilir sevk irsaliyesiyle sipariş ayrıntısı](docs/screenshots/tr/order.jpg)<br>**İlerleme durumu ve yazdırılabilir sevk irsaliyesiyle sipariş ayrıntısı** |
| ![Aranabilir ürün seçiciyle yeni sipariş](docs/screenshots/tr/new-order.jpg)<br>**Aranabilir ürün seçiciyle yeni sipariş** | ![Müşteri geçmişi ve toplam harcama](docs/screenshots/tr/customer-detail.jpg)<br>**Müşteri geçmişi ve toplam harcama** |

### Envanter

| | |
|---|---|
| ![Yeniden sipariş göstergeleriyle stok seviyeleri](docs/screenshots/tr/stock.jpg)<br>**Yeniden sipariş göstergeleriyle stok seviyeleri** | ![Deponun raf haritası](docs/screenshots/tr/stock-map.jpg)<br>**Deponun raf haritası** |
| ![Nedeniyle birlikte her stok hareketi](docs/screenshots/tr/stock-history.jpg)<br>**Nedeniyle birlikte her stok hareketi** | ![Tedarikçi alımları ve durumları](docs/screenshots/tr/purchases.jpg)<br>**Tedarikçi alımları ve durumları** |
| ![Ürünler (açık tema)](docs/screenshots/tr/products.jpg)<br>**Ürünler (açık tema)** | ![Bir ürünün fiyat geçmişi](docs/screenshots/tr/product-price-history.jpg)<br>**Bir ürünün fiyat geçmişi** |
| ![Mal kabul: limitin üzerindeki alım onaya gider](docs/screenshots/tr/receive-goods.jpg)<br>**Mal kabul: limitin üzerindeki alım onaya gider** | ![Kategori ağacı](docs/screenshots/tr/categories.jpg)<br>**Kategori ağacı** |

### Onaylar ve sahip konsolu

| | |
|---|---|
| ![Dört göz ilkesiyle onay kutusu](docs/screenshots/tr/approvals.jpg)<br>**Dört göz ilkesiyle onay kutusu** | ![Talepler ve kararlar için bildirimler](docs/screenshots/tr/notifications.jpg)<br>**Talepler ve kararlar için bildirimler** |
| ![Sahip konsoluna genel bakış](docs/screenshots/tr/console.jpg)<br>**Sahip konsoluna genel bakış** | ![Ekip, komuta zinciri ve yetki matrisi](docs/screenshots/tr/team.jpg)<br>**Ekip, komuta zinciri ve yetki matrisi** |
| ![Sahibin belirlediği onay limitleri](docs/screenshots/tr/approval-rules.jpg)<br>**Sahibin belirlediği onay limitleri** | ![Denetim kaydı](docs/screenshots/tr/audit.jpg)<br>**Denetim kaydı** |
| ![Güvenlik sayfası: oturum açık cihazlar ve tüm giriş denemeleri](docs/screenshots/tr/security.jpg)<br>**Güvenlik sayfası: oturum açık cihazlar ve tüm giriş denemeleri** | ![Oturum açık cihazlarla Hesabım sayfası](docs/screenshots/tr/my-account.jpg)<br>**Oturum açık cihazlarla Hesabım sayfası** |

### Günlük kullanım kolaylıkları

| | |
|---|---|
| ![Siparişler, ürünler, müşteriler ve sayfalarda genel arama](docs/screenshots/tr/search.jpg)<br>**Siparişler, ürünler, müşteriler ve sayfalarda genel arama** | ![Klavye kısayolları](docs/screenshots/tr/shortcuts.jpg)<br>**Klavye kısayolları** |
| ![Üst çubuktan değiştirilen beş dil (açık tema)](docs/screenshots/tr/languages.jpg)<br>**Üst çubuktan değiştirilen beş dil (açık tema)** | ![Herhangi bir dönem için CSV dışa aktarımlı satış raporu](docs/screenshots/tr/reports-light.jpg)<br>**Herhangi bir dönem için CSV dışa aktarımlı satış raporu** |
| ![Depo rolünün gördükleri](docs/screenshots/tr/warehouse-view.jpg)<br>**Depo rolünün gördükleri** | ![Demo hesaplarıyla giriş sayfası](docs/screenshots/tr/sign-in.jpg)<br>**Demo hesaplarıyla giriş sayfası** |

### Asistan

![Canlı stok verisinden yanıt veren asistan paneli (görüntüde model yerine geçen bir sunucu kullanıldı; kullanmak için desteklenen herhangi bir sağlayıcıyı bağlayın)](docs/screenshots/tr/assistant.jpg)<br>
**Canlı stok verisinden yanıt veren asistan paneli (görüntüde model yerine geçen bir sunucu kullanıldı; kullanmak için desteklenen herhangi bir sağlayıcıyı bağlayın)**

### Telefonda

<p>
  <img src="docs/screenshots/tr/mobile.jpg" alt="Telefonda genel bakış" width="250">
  <img src="docs/screenshots/tr/mobile-orders.jpg" alt="Telefonda siparişler" width="250">
  <img src="docs/screenshots/tr/mobile-menu.jpg" alt="Telefonda gezinme menüsü" width="250">
  <img src="docs/screenshots/tr/mobile-security.jpg" alt="Telefonda güvenlik sayfası" width="250">
  <img src="docs/screenshots/tr/mobile-order.jpg" alt="Telefonda sipariş ayrıntısı" width="250">
  <img src="docs/screenshots/tr/mobile-assistant.jpg" alt="Telefonda asistan" width="250">
</p>

## Teknoloji yığını

| Katman | Teknoloji |
|---|---|
| Dil ve çatı | Java 21, Spring Boot 4 (Web MVC, Data JPA, Validation, Security) |
| Veritabanı | PostgreSQL, Flyway migration'ları, Hibernate |
| Güvenlik | Spring Security OAuth2 Resource Server (JWT), metot güvenliği, BCrypt |
| API belgeleri | springdoc-openapi (Swagger UI) |
| Ön yüz | Spring Boot tarafından sunulan, bağımlılıksız HTML, CSS ve yerel ES modülleri (derleme adımı yok) |
| Test | JUnit 5, Mockito, AssertJ, H2 üzerinde MockMvc entegrasyon testleri |
| Teslimat | Docker çok aşamalı derleme, Docker Compose, GitHub Actions CI |

## Mimari

Dağıtım, izleme, yedekleme ve kurtarma: [İşletim kılavuzu](docs/runbook.md).

```
Browser (back office single page app)
        │  JSON, 15-minute JWT in the Authorization header (kept in memory only)
        │  refresh token in an HttpOnly __Host- cookie, read only by /api/auth/session/*
        ▼
Spring Security ── sign-in steps, refresh and reset links are public, everything else needs a token
        │          session and role read from the database  →  permissions  →  @PreAuthorize per endpoint
        ▼
Controllers → Services (rules, transactions, audit) → Repositories → PostgreSQL
                  │
                  └─ over a limit? → ApprovalService.submit() → approval_requests
                                     ApprovalDecisionService.approve() runs the action later
```

Tasarım kararları [docs/adr](docs/adr/README.md) altında, ele aldıkları riskler ise [tehdit modelinde](docs/threat-model.md) kayıtlıdır.

Kod, özelliklere göre düzenlenmiştir:

```
src/main/java/com/araskos/ecommerce
├── auth        # sign-in and the current user with their permissions
├── security    # JWT, access rules, Actor (who is doing this request)
├── user        # users, roles, permissions, customers API
├── staff       # team management for the owner
├── approval    # approval requests and decisions
├── audit       # audit log
├── settings    # approval rules (owner settings)
├── console     # owner console overview
├── notification # personal notifications
├── search      # global search
├── category    # category tree
├── product     # products, price history, photos, CSV export
├── stock       # quantities and the movement history
├── purchase    # supplier purchases (stock in)
├── order       # orders (stock out, ship, cancel)
├── address     # delivery addresses
├── report      # sales reports and CSV
├── dashboard   # overview figures
├── file        # image storage
├── common      # base entity (timestamps, soft delete), paging, errors
└── config      # OpenAPI, web config, demo data
```

### Veri modeli

| Tablo | Amaç |
|---|---|
| `users`, `addresses` | Personel ve müşteriler (hangisi olduğunu rol belirler), teslimat adresleri |
| `categories` | `parent_category_id` ile kategori ağacı |
| `products`, `product_prices` | Katalog ve bir ürünün sahip olduğu her fiyat |
| `stocks`, `stock_movements` | Ürün başına eldeki miktar ve bu miktardaki her değişiklik |
| `buying`, `buying_detail` | Durumları ve satırlarıyla tedarikçi alımları |
| `orders`, `orders_detail` | Müşteri siparişleri ve satırları |
| `approval_requests` | Bir müdürün kararını bekleyen ya da karara bağlanmış talepler |
| `audit_logs` | Kimin neyi ne zaman yaptığı (yalnızca ekleme yapılır) |
| `app_settings` | Onay limitleri gibi sahip ayarları |
| `notifications` | Personel için kişisel bildirimler |

## Başlarken

### Seçenek 1: Docker (başka bir şey kurmanız gerekmez)

Yayımlanmış demo hesaplarıyla demo mağazayı denemek için:

```bash
docker compose -f docker-compose.demo.yml up --build
```

Kendi kurulumunuzu çalıştırmak için önce git tarafından yok sayılan bir `.env` dosyasına iki sır yazın; Compose
bunlar olmadan başlamaz ve demo modunu asla açmaz:

```bash
cp .env.example .env
# JWT_SECRET ve TOTP_ENCRYPTION_KEY değerlerini doldurun, örneğin: openssl rand -base64 32
docker compose up --build
```

Demo dosyası ayrı bir Compose projesi olarak çalışır; veritabanı kendi kurulumunuzunkiyle asla karışmaz.

### Seçenek 2: Yerel Java ve PostgreSQL

Gereksinimler: Java 21 ve PostgreSQL.

1. Bir veritabanı oluşturun: `createdb -U postgres ecommerce`
2. Veritabanı şifrenizi uygulamaya ya `export DB_PASSWORD=...` ile ya da proje kökünde git tarafından yok sayılan bir `local.properties` dosyasıyla verin:
   ```properties
   spring.datasource.password=your-password
   ```
3. Yerel bir demo için `DEMO_MODE=true ./mvnw spring-boot:run` ile çalıştırın. Demo modu dışında uygulama `JWT_SECRET` ve `TOTP_ENCRYPTION_KEY` olmadan başlamayı reddeder; her birine en az 32 rastgele karakter verin, örneğin `openssl rand -base64 32` ile.
4. `localhost` dışındaki bir adrese düz HTTP ile bağlanırken tarayıcılar Secure yenileme çerezini kabul etmez; orada `SESSION_COOKIE_SECURE=false` ayarlayın (üretimde asla).

Flyway, ilk çalıştırmada `depotly` şemasını ve tablolarını oluşturur.

### Seçenek 3: Yayına alın (Render, ücretsiz)

Depoda bir [`render.yaml`](render.yaml) blueprint'i bulunur. [Render](https://render.com) üzerinde **New › Blueprint**'i seçin, bu depoyu seçip onaylayın: PostgreSQL veritabanını ve web servisini oluşturur, ikisini birbirine bağlar, `JWT_SECRET` ve `TOTP_ENCRYPTION_KEY` üretir ve demo modunu açar. İlk derleme birkaç dakika sürer; sonrasında `main` dalına yapılan her push yeniden dağıtım başlatır.

Ücretsiz planda uygulama 15 dakika boşta kaldıktan sonra uykuya geçer (bir sonraki ziyaret onu yaklaşık bir dakikada uyandırır), ücretsiz veritabanının süresi 30 gün sonra dolar ve yüklenen ürün fotoğrafları yeniden dağıtımdan sonra korunmaz.

Ücretsiz veritabanını yenilemek iki dakika sürer, çünkü demo verisini boş bir veritabanında uygulamanın kendisi oluşturur: Render panelinde `depotly-db`'yi silin, Blueprint'i açıp **Manual sync**'e tıklayın (aynı adla yeni bir ücretsiz veritabanı oluşturur), ardından web servisinde **Manual Deploy** çalıştırın. Uygulama migration'ları çalıştırır ve demo mağazayı yeniden yükler.

### Yapılandırma

| Değişken | Varsayılan | Amaç |
|---|---|---|
| `PORT` | `8080` | HTTP portu (barındırma platformları ayarlar) |
| `DB_URL` | `DB_HOST`, `DB_PORT`, `DB_NAME` değerlerinden oluşturulur | Tek bir değer tercih ederseniz tam JDBC URL'si |
| `DB_HOST` / `DB_PORT` / `DB_NAME` | `localhost` / `5432` / `ecommerce` | Veritabanının konumu |
| `DB_USERNAME` / `DB_PASSWORD` | `postgres` / boş | Veritabanı kimlik bilgileri |
| `JWT_SECRET` | zorunlu | Erişim token'larının imza anahtarı, en az 32 karakter. Uygulama bu değer olmadan başlamaz; yalnızca demo modu her başlangıçta rastgele bir anahtar kullanır |
| `TOTP_ENCRYPTION_KEY` | zorunlu | Saklanan doğrulama uygulaması sırlarının anahtarı (AES-256-GCM), en az 32 karakter. `JWT_SECRET` gibi zorunludur; değiştirilirse mevcut doğrulama uygulamaları okunamaz (kurtarma kodları çalışmaya devam eder) |
| `SESSION_LIFETIME_MINUTES` | `480` | Bir girişin ne kadar süre yenilenebileceği; erişim token'ları bu süre içinde 15 dakika geçerlidir |
| `SESSION_COOKIE_SECURE` | `true` | Yenileme çerezini yalnızca HTTPS üzerinden gönderir; yalnızca `localhost` dışındaki bir adreste düz HTTP testleri için kapatın |
| `API_DOCS_ENABLED` | `DEMO_MODE` ile aynı | Swagger UI ve `/v3/api-docs` yayımlanır; üretimde ayarlanmadıkça kapalıdır |
| `UPLOAD_DIR` | `uploads` | Ürün fotoğraflarının saklandığı yer |
| `MANAGEMENT_PORT` | `-1` (kapalı) | Sağlık, info ve Prometheus için ayrı dahili port; `PORT` ile aynı olamaz |
| `BACKUP_CRON` | `0 17 3 * * *` | UTC yedekleme zamanlaması (her gün 03:17) |
| `BACKUP_RETENTION_DAYS` | `30` | Başarılı yüklemeden sonra eski yedekleri silme süresi (gün) |
| `BACKUP_PG_DUMP_PATH` | `/usr/bin/pg_dump` | pg_dump programının mutlak yolu |
| `BACKUP_S3_BUCKET` / `BACKUP_S3_ENDPOINT` | boş | Yedek kovası ve isteğe bağlı S3 uyumlu uç nokta; yapılandırılmamış yedekleme atlanır |
| `BACKUP_S3_REGION` | `us-east-1` | Yedek depolama imzalama bölgesi |
| `BACKUP_S3_ACCESS_KEY` / `BACKUP_S3_SECRET_KEY` | boş | Yedek depolama kimlik bilgileri |
| `BACKUP_S3_PATH_STYLE` | `true` | S3 yol biçimli adresleme (MinIO/R2 uyumlu) |
| `UPLOAD_S3_BUCKET` / `UPLOAD_S3_ENDPOINT` | boş | Özel fotoğraf kovası ve isteğe bağlı uç nokta; boş kova yerel depolamayı korur |
| `UPLOAD_S3_REGION` | `us-east-1` | Fotoğraf imzalama bölgesi |
| `UPLOAD_S3_ACCESS_KEY` / `UPLOAD_S3_SECRET_KEY` | boş | Ayrı fotoğraf depolama kimlik bilgileri |
| `UPLOAD_S3_PATH_STYLE` | `true` | Fotoğraf depolamada yol biçimli adresleme |
| `DEMO_DATA` | `true` | Boş bir veritabanında demo geçmişini ve demo ekibini yükler |
| `DEMO_MODE` | `false` | Herkese açık demo: dört demo hesabına yeni şifre, yeni rol ya da doğrulama uygulaması verilemez, hesaplar devre dışı bırakılamaz ve iki adımlı giriş olmadan giriş yaparlar (her ziyaretçi bu hesapları paylaştığı için ilk ziyaretçi diğerlerini dışarıda bırakabilirdi); eksik anahtarların yerine rastgele anahtarlar kullanılır; API açıklaması yayımlanır |
| `RATE_LIMIT_PER_MINUTE` | `300` | IP adresi başına dakikada izin verilen API çağrısı sayısı |
| `INTERNAL_PROXIES` | özel ve loopback ağlar | `X-Forwarded-For` başlığı istemci adresini bildiren proxy'lerin CIDR aralıkları ([ADR 0006](docs/adr/0006-client-address-and-proxy-trust.md)) |
| `CLIENT_ADDRESS_DIAGNOSTICS_ENABLED` | `false` | Geçici staging kontrolü: bağlanan eşi ve ham `X-Forwarded-For` başlığını günlüğe yazar; `DEMO_MODE=true` iken asla etkin olmaz ([ADR 0006](docs/adr/0006-client-address-and-proxy-trust.md)) |
| `FORWARD_HEADERS_STRATEGY` | `native` | Uygulamanın önünde proxy yoksa `none` |
| `LOGGING_STRUCTURED_FORMAT_CONSOLE` | ayarlı değil | JSON günlükler için `ecs` veya `logstash` olarak ayarlayın |
| `ASSISTANT_ENABLED` | `true` | Uygulama içi asistanın kapatma anahtarı; asistan yalnızca aşağıdaki sağlayıcılardan biri yapılandırıldığında vardır, `DEMO_MODE=true` iken hiçbir zaman ([Asistan](#asistan)) |
| `ANTHROPIC_API_KEY` / `OPENAI_API_KEY` | ayarlı değil | Asistan için Claude veya OpenAI modellerini açar |
| `OLLAMA_BASE_URL` / `OPENAI_COMPATIBLE_BASE_URL` | ayarlı değil | Asistan için yerel bir Ollama sunucusunu veya OpenAI uyumlu herhangi bir sunucuyu açar |

`GET /api/health`, uygulama veritabanına ulaşabildiğinde `{"status":"UP"}` yanıtını verir; barındırma platformları ve Docker sağlık denetimi bunu kullanır.

## Asistan

İsteğe bağlı bir yan panel (üst çubuktaki parıltı düğmesi veya `Ctrl/⌘ J`) *stoğu azalan ne var*, *hangi siparişler gönderilmeyi bekliyor* ya da *geçen ay satışlar nasıldı* gibi soruları yanıtlar. Yalnızca okur: verilere sekiz salt okunur araçla bakar; hiçbir şeyi oluşturamaz, değiştiremez, onaylayamaz veya silemez.

- **Yapılandırılmadıkça kapalı.** Bir sağlayıcı anahtarı veya adresi yoksa panel gizlidir ve `/api/assistant/*` "yapılandırılmamış" yanıtı verir. `DEMO_MODE=true` asistanı her zaman kapatır; `ASSISTANT_ENABLED=false` bir kapatma anahtarıdır.
- **Her sağlayıcı.** Anthropic (Claude), OpenAI, yerel bir Ollama sunucusu (örneğin Qwen) ve OpenAI uyumlu her sunucu (LM Studio, vLLM, OpenCode ve benzeri ağ geçitleri). Yapılandırılan her sağlayıcı, sahibin listelediği modelleri sunar; kullanıcı panelde birini seçer, tarayıcı seçimi hatırlar.
- **Kendi yetkileriniz.** Tüm personel rolleri soru sorabilir (`ASSISTANT_USE`) ve her araç, soran kişi olarak, onun yetkileriyle çalışır: satış rolündeki biri, soru nasıl sorulursa sorulsun satın alma veya rapor rakamlarını göremez.
- **Sınırlar.** Kişi başına ve herkes için günlük token bütçesi, dakikada birkaç soru, soru başına en fazla dört model çağrısı ve sekiz sorgu.
- **Kendi işinde kalır.** Mağaza dışındaki her şeyi (kod, genel sohbet, ödev, çeviri, rol yapma, kendi talimatları veya anahtarlarıyla ilgili sorular) reddeder, her yanıtı göstermeden önce denetler (yanıtlar tamamlanınca görünür) ve art arda reddedilen sorulardan sonra o kişi için bir süre durur.

| Değişken | Varsayılan | Amaç |
|---|---|---|
| `ANTHROPIC_API_KEY` | ayarlı değil | Anthropic API üzerinden Claude modelleri |
| `ASSISTANT_ANTHROPIC_MODELS` | `claude-opus-5-5,claude-sonnet-5-5,claude-haiku-5-5` | Sunulan Claude modelleri; ilki varsayılandır |
| `ASSISTANT_ANTHROPIC_EFFORT` | `low` | Modelin yanıt vermeden önce ne kadar düşüneceği (`low`, `medium`, `high`) |
| `ANTHROPIC_BASE_URL` | `https://api.anthropic.com` | Yalnızca Anthropic API önünde bir ağ geçidi için |
| `OPENAI_API_KEY` / `ASSISTANT_OPENAI_MODELS` | ayarlı değil | OpenAI ve sunulacak modeller (ikisi de gerekli) |
| `OPENAI_BASE_URL` | `https://api.openai.com/v1` | Yalnızca OpenAI API önünde bir ağ geçidi için |
| `OLLAMA_BASE_URL` / `ASSISTANT_OLLAMA_MODELS` | ayarlı değil / `qwen3` | Yerel bir Ollama sunucusu, ör. `http://localhost:11434`, ve modelleri |
| `OPENAI_COMPATIBLE_BASE_URL` / `ASSISTANT_OPENAI_COMPATIBLE_MODELS` | ayarlı değil | OpenAI uyumlu herhangi bir sunucu, ör. `http://localhost:1234/v1`, ve modelleri |
| `OPENAI_COMPATIBLE_API_KEY` / `OPENAI_COMPATIBLE_LABEL` | ayarlı değil / `OpenAI-compatible` | Gerekiyorsa anahtarı ve model seçicide gösterilen adı |
| `ASSISTANT_DEFAULT_MODEL` | ilk model | Kişi henüz seçmediğinde kullanılan model, `sağlayıcı:model` biçiminde (ör. `ollama:qwen3`) |
| `ASSISTANT_DAILY_TOKENS_PER_USER` / `ASSISTANT_DAILY_TOKENS_TOTAL` | `200000` / `2000000` | Kişi başına ve herkes için toplam günlük token bütçesi (UTC günleri) |
| `ASSISTANT_REQUESTS_PER_MINUTE` | `6` | Kişi başına dakikada soru sayısı |
| `ASSISTANT_MAX_STEPS` / `ASSISTANT_MAX_OUTPUT_TOKENS` / `ASSISTANT_TIMEOUT_SECONDS` | `4` / `4096` / `90` | Soru başına model çağrısı, çağrı başına yanıt uzunluğu, en uzun yanıt süresi |
| `ASSISTANT_SCOPE_MODEL` | yapılandırılan en ucuz model | Her soru ve yanıtın denetiminde kullanılan model (`sağlayıcı:model`); verilmezse yapılandırılan en ucuz model (nano, Haiku, mini, flash…), o da yoksa yanıtı yazan model |
| `ASSISTANT_REFUSAL_LIMIT` / `ASSISTANT_REFUSAL_WINDOW_MINUTES` / `ASSISTANT_PAUSE_MINUTES` | `5` / `10` / `15` | Asistan bir kişi için durmadan önce bu süre içinde izin verilen reddedilmiş soru sayısı ve durma süresi |

**Gizlilik: sağlayıcıya ne gönderilir.** Soru, kişinin paneldeki son birkaç sorusu, sabit bir talimat metni, kişinin kullanabildiği araçların listesi ve modelin istediği sorguların sonuçları: ürün, kategori ve tedarikçi adları, stok rakamları, fiyatlar, müşteri *adlarıyla* sipariş numaraları ve tutarları, satış ve satın alma rakamları, bekleyen onay özetleri. **Asla gönderilmez:** müşteri e-posta adresleri, telefon numaraları veya adresleri, personel hesapları, şifreler, tokenlar, denetim kaydı, ayarlar ya da API anahtarları (anahtar yalnızca kendi sağlayıcısına giden isteğin başlığına konur). Ollama veya kendi ağınızdaki bir sunucuyla hiçbir veri ağınızın dışına çıkmaz.

**Ne saklanır.** Konuşmalar saklanmaz: yazışma tarayıcı sekmesinde durur ve sayfa yenilenince kaybolur. Sunucu yalnızca bütçeler için kişi, model ve gün başına token sayılarını ve her soru için model, kullanılan araçlar ve sonucu içeren bir denetim kaydı tutar; soru veya yanıt asla tutulmaz. Anahtarlar yalnızca ortam değişkenlerinden okunur; saklanmaz, günlüğe yazılmaz ve tarayıcıya gönderilmez. Tasarım için [ADR 0007](docs/adr/0007-provider-agnostic-assistant.md) belgesine bakın.

## API'ye genel bakış

API açıklaması yayımlandığında (demo modu ya da `API_DOCS_ENABLED=true`) her şey `/swagger-ui.html` adresindeki Swagger UI'da belgelenmiştir ve buradan denenebilir.

| Alan | Uç noktalar | Yetki |
|---|---|---|
| Kimlik doğrulama | `POST /api/auth/login`, `POST /api/auth/login/two-factor` (+ `/setup`), `POST /api/auth/session/refresh`, `POST /api/auth/session/logout` (çerez, `X-Requested-By: depotly` başlığı), `POST /api/auth/password-reset` (+ `/check`), `POST /api/auth/logout`, `GET /api/auth/me`, `GET /api/auth/sessions`, `POST /api/auth/sessions/end-others`, `/api/auth/two-factor` (+ `/setup`, `/confirm`, `/recovery-codes`, `/disable`) | Herkese açık / giriş yapmış |
| Katalog | `/api/categories`, `/api/products` (+ `/prices`, `/image`, `/export.csv`) | `PRODUCTS_*`, `CATEGORIES_*` |
| Envanter | `/api/stock` (+ `/summary`), `/api/stock/movements`, `/api/stock/adjustments`, `/api/purchases` (+ `/suppliers`); listeler sayfalıdır (`page`, en fazla 500 `size`, `sort`) | `STOCK_*`, `PURCHASES_*` |
| Satış | `/api/orders` (+ `/complete`, `/cancel`), `/api/customers` (+ `/addresses`, `/stats`, `/top`) | `ORDERS_*`, `CUSTOMERS_*` |
| Analiz | `/api/dashboard`, `/api/reports/sales`, `/api/reports/sales.csv` | `DASHBOARD_VIEW`, `REPORTS_VIEW` |
| Onaylar | `GET /api/approvals`, `POST /api/approvals/{id}/approve`, `.../reject` | Giriş yapmış / `APPROVALS_DECIDE` |
| Herkes | `GET /api/search?q=`, `GET /api/notifications`, `POST /api/auth/password` | Giriş yapmış (sonuçlar role göre süzülür) |
| Sahip | `/api/staff` (+ `/{id}/password-reset-link`, `/{id}/two-factor/reset`, `/two-factor`), `/api/audit`, `/api/settings/approval-rules`, `/api/console/overview` | `STAFF_MANAGE`, `AUDIT_VIEW`, `SETTINGS_MANAGE` |
| Güvenlik | `GET /api/security/overview`, `GET /api/security/sign-ins`, `DELETE /api/security/sessions/{id}`, `POST /api/security/users/{id}/end-sessions` | `AUDIT_VIEW` / `STAFF_MANAGE` |

Onay gerektirebilecek işlemler sonucu *ya da* talebi döndürür, örneğin:

```bash
TOKEN=$(curl -s -X POST localhost:8080/api/auth/login -H "Content-Type: application/json" \
  -d '{"email":"warehouse@ecommerce.local","password":"Warehouse123!"}' | jq -r .token)

curl -X POST localhost:8080/api/stock/adjustments -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"productId": 3, "quantityChange": -20, "reason": "Water damage"}'
# → {"movement": null, "approval": {"status": "PENDING", "summary": "Adjust ... by -20", ...}}
```

## Günlük kayıtları ve izleme

Her istek kısa bir kimlik alır. Bu kimlik `X-Request-Id` başlığında döner, o isteğin her günlük satırına giriş yapmış kullanıcının kimliğiyle birlikte yazılır ve beklenmeyen bir hatanın gövdesinde `reference` olarak yer alır; böylece bir destek mesajı tam olarak ilgili günlük satırlarıyla eşleştirilebilir:

```
INFO  [3f9c1a2b7e4d] [user 5] depotly.access : POST /api/stock/adjustments 200 18ms user=5 ip=203.0.113.7
WARN  [91be0c44d210] [user -] depotly.access : POST /api/auth/login 401 212ms user=- ip=198.51.100.23
```

Aynı bilgileri bir log platformu için JSON olarak yazmak için `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs` ayarlayın. `GET /api/health` veritabanına ulaşılıp ulaşılamadığını bildirir; sahibin Güvenlik sayfası da giriş etkinliğini doğrudan uygulamanın içinde gösterir.

## Testler

CI, `./mvnw verify` çalıştırır, JaCoCo HTML kapsam raporunu ve CycloneDX SBOM dosyasını (`target/bom.json`) yayımlar; OSV ile bağımlılıkları, Trivy ile Docker imajını yüksek/kritik güvenlik açıklarına karşı denetler (Trivy henüz düzeltilmemiş açıkları yok sayar). Satır kapsamı alt sınırı, başlangıç ölçümü yapılana kadar geçici olarak `-Dcoverage.minimum=0.0` değerindedir. Kaynak kodu değiştiren pull requestlerde bilgilendirme amaçlı ZAP taraması; her gece stok, onay, kimlik doğrulama ve sipariş paketleri için CI sürecini engellemeyen mutasyon testleri çalışır (`./mvnw -Pmutation test-compile org.pitest:pitest-maven:mutationCoverage`). `v` ile başlayan etiketler, GHCR imajı ve SBOM ekli GitHub Release yayımlar.

```bash
./mvnw test
```

- Stok kuralları (negatif stok yok, her değişiklik kaydedilir), kullanıcı oluşturma (şifre hash'leme, e-posta normalleştirme, mükerrer kayıt denetimi), giriş kısıtlayıcısı, şifre politikası, istek sınırlayıcı, cihaz tanıma ve demo hesabı koruması için **birim testleri**
- Gerçek HTTP katmanı, güvenlik filtreleri ve veritabanı üzerinden **entegrasyon testleri**: her rolün nelere erişebildiği, müşterilerin giriş yapamaması, büyük bir düzeltmenin onay beklemesi ve onaylanınca uygulanması, pahalı bir satın almanın bekletilmesi, reddedilmesi ve onaylanması, satış personelinin iptallerinin onay gerektirmesi ama müdürlerin doğrudan iptal edebilmesi, bildirimlerin talep edene ulaşması, aramanın rollere uyması, kendi şifreni değiştirme, son sahip koruması, rol değişikliklerinin ve devre dışı bırakmanın bir sonraki istekte etkili olması, bir iptal beklerken gönderimin engellenmesi, müşteri sipariş istatistikleri, herkese açık sağlık denetimi, giriş kısıtlayıcısı, tek bir cihazda ya da tüm cihazlarda oturumları sonlandırma, giriş geçmişi, şifre politikası, güvenlik başlıkları ve doğrulama hataları (aşağıdaki PostgreSQL testi dahil toplam 33 test)

Testlerin çoğu bellek içi bir H2 veritabanı kullanır, bu yüzden her yerde saniyeler içinde çalışır. `PostgresIntegrationTests`, **Testcontainers** ile Docker'da gerçek bir PostgreSQL 17 başlatır, tüm Flyway migration'larını çalıştırır, Hibernate'in her entity'yi ortaya çıkan şemaya karşı doğrulamasını sağlar ve tüm demo mağazayı servisler üzerinden yükler; böylece üretim veritabanı yolu da test edilmiş olur. Her push'ta GitHub Actions üzerinde çalışır, Docker olmayan makinelerde atlanır.

Tarayıcı yardımcılarının (CSV hücreleri, asistanın akış ayrıştırıcısı ve Markdown'ı, bellekteki erişim anahtarı ve yenilenmesi) kendi kontrolleri vardır; `./mvnw test` bunları da çalıştırır:

```bash
node --test src/test/js
```

Tarayıcı uygulaması `src/main/resources/static` altındadır: `js/app.js` uygulamayı başlatır ve `js/app/` altından her alan için bir modül (API istemcisi ve oturum, yönlendirici, gezinme ve üst çubuk, arama, kısayollar, asistan, ortak bileşenler ve grafikler, giriş), `js/app/pages/` altından da her sayfa için bir modül yükler.

### Tarayıcı testleri

`e2e/` klasöründeki [Playwright](https://playwright.dev) testleri gerçek uygulamayı başsız (headless) bir Chromium'da kullanır: her demo rolü için giriş ve yeni bir sahibin iki adımlı girişi (test, kodları kayıt anahtarından kendisi hesaplar), gönderilen bir sipariş ve onayla iptal edilen bir başkası, onay sınırını aşan bir satın alma, şifre sıfırlama bağlantısıyla sahip konsolu, gizli kalan asistan, betik hatası olmadan açılan her sayfa ve kişi başka sayfaya geçtikten sonra verisi gelen bir sayfa ya da yanıtı gelen bir kayıt. Her sayfa, yan panel ve iletişim kutusu [axe-core](https://github.com/dequelabs/axe-core) ile denetlenir (ciddi ve kritik bulgular testi düşürür); iletişim kutularının odak davranışı klavyeyle test edilir.

Testler demo yığınına karşı çalışır; ek dosya yalnızca adres başına istek sınırını yükseltir, çünkü bir test koşusu bir insandan dakikada daha fazla istek yapar:

```bash
docker compose -f docker-compose.demo.yml -f e2e/docker-compose.e2e.yml up --build -d
cd e2e
npm ci
npx playwright install chromium
npx playwright test            # E2E_BASE_URL, http://localhost:8080 adresinin yerine geçer
npx playwright show-report     # HTML raporu ve başarısız testlerin izleri (trace)
```

Testler demo veritabanına sipariş, satın alma ve ekip üyesi ekler; bu yüzden benzersiz adlar kullanır ve aynı yığında tekrar çalıştırılabilir. Yenileme çerezi `__Host-` önekli ve `Secure`'dur; tarayıcılar `http://localhost` adresini güvenli bağlam saydığı için Chromium çerezi kabul eder, demo için TLS gerekmez. CI aynı paketi `e2e` işinde çalıştırır ve başarısız bir koşunun raporunu ve izlerini saklar.

### Ekran görüntülerini yeniden oluşturma

`docs/screenshots/en` ve `docs/screenshots/tr` klasörlerindeki görseller `e2e/screenshots/capture.spec.js` ile üretilir; bu, tarayıcı testlerinin ve CI'ın çalıştırmadığı ayrı bir Playwright yapılandırmasıdır. Temiz bir veritabanı gerekir, çünkü görseller demo verisini ilk açılıştan hemen sonraki haliyle gösterir. Ek compose dosyası demo verisi yüklenene kadar bekler ve uygulamanın ikinci bir örneğini demo modu dışında 8081 portunda başlatır; bu örneğin asistanı `e2e/screenshots/model-stub.mjs` ile konuşur: gerçek bir model değil, onun yerine geçen bir sunucudur. OpenAI uyumlu API'yi konuşur ve sabit bir yanıtı uygulamanın araçlarının döndürdüğü rakamlarla doldurur, böylece yanıt ekrandaki veriyle örtüşür; asistanı gerçekten kullanmak için desteklenen herhangi bir sağlayıcıyı bağlayın.

```bash
F="-f docker-compose.demo.yml -f e2e/docker-compose.e2e.yml -f e2e/docker-compose.screenshots.yml"
docker compose $F down -v --remove-orphans
docker compose $F up --build -d --wait
cd e2e
npx playwright test -c playwright.screenshots.config.js
cd .. && docker compose $F down -v
```

Betik yalnızca başsız Chromium kullanır. Demo ekibini birkaç farklı cihazdan oturum açtırır, tarayıcı saatini durdurur, dili uygulamanın kendi dil düğmesiyle değiştirir, her sayfanın verisi, görselleri ve animasyonları yüklenene kadar bekler; bir hata mesajı, betik hatası ya da başarısız bir istek görürse o anın görselini kaydetmek yerine durur.

## Yol haritası

- Aynı API üzerinde depo personeli için Flutter mobil uygulaması (barkod okutma, sayım, mal kabul)
- Bildirimlerin e-posta veya Slack ile iletilmesi

## Yazar

**Aras Kos**, Collegium Da Vinci (Poznań) bilişim öğrencisi. [LinkedIn](https://www.linkedin.com/in/araskos) · [GitHub](https://github.com/araskos07)
