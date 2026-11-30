package com.araskos.ecommerce.common;

import com.araskos.ecommerce.purchase.PurchaseController;
import com.araskos.ecommerce.purchase.PurchaseService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CsvTranslationsTest {
    private static final String CSV = Csv.row("date", "supplier", "invoice", "status", "units", "total_cost_eur")
            + Csv.row("2026-11-30", "=Acme,\n\"Shop\"", "INV-1", "RECEIVED", 2, -10);

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "en|Date,Supplier,Invoice,Status,Units,Total cost (EUR)|Received",
            "pl|Data,Dostawca,Faktura,Status,Sztuki,Koszt całkowity (EUR)|Przyjęte",
            "tr|Tarih,Tedarikçi,Fatura,Durum,Adet,Toplam maliyet (EUR)|Teslim alındı",
            "de|Datum,Lieferant,Rechnung,Status,Stück,Gesamtkosten (EUR)|Eingegangen",
            "es|Fecha,Proveedor,Factura,Estado,Unidades,Coste total (EUR)|Recibido"
    })
    void purchaseEndpointExportsEachLanguageAndQueryOverridesHeader(String lang, String header, String received) throws Exception {
        String body = mvc().perform(get("/api/purchases/export.csv").param("lang", lang)
                        .header("Accept-Language", "es"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).isEqualTo(header + "\r\n"
                + Csv.row("2026-11-30", "=Acme,\n\"Shop\"", "INV-1", received, 2, -10));
        assertThat(body).contains("\"'=Acme,").contains(",-10\r\n");
    }

    @Test
    void endpointNegotiatesRegionalWeightedLanguagesAndDefaultsToEnglish() throws Exception {
        MockMvc mvc = mvc();
        assertThat(mvc.perform(get("/api/purchases/export.csv")
                        .header("Accept-Language", "fr-FR, tr-TR;q=0.9, de;q=0.5"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8))
                .startsWith("Tarih,Tedarikçi,").contains("Teslim alındı");
        for (String header : List.of("fr-FR", "invalid_!", "de;q=0")) {
            assertThat(mvc.perform(get("/api/purchases/export.csv").param("lang", "unsupported")
                            .header("Accept-Language", header))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8))
                    .startsWith("Date,Supplier,");
        }
        assertThat(mvc.perform(get("/api/purchases/export.csv"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8))
                .startsWith("Date,Supplier,");
    }

    @Test
    void everyBundleCoversAllExportHeadersAndEnums() {
        for (String lang : List.of("en", "pl", "tr", "de", "es")) {
            ResourceBundle bundle = ResourceBundle.getBundle("i18n.csv", Locale.forLanguageTag(lang));
            for (String headers : List.of("id,sku,name,category,price_eur,stock,reorder_level,stock_value_eur",
                    "date,supplier,invoice,status,units,total_cost_eur",
                    "order_number,date,status,customer,email,sku,product,category,quantity,unit_price_eur,line_total_eur")) {
                for (String key : headers.split(",")) {
                    assertThat(bundle.getString("header." + key)).isNotBlank();
                }
            }
            for (String value : List.of("PENDING", "COMPLETED", "CANCELLED", "RECEIVED", "PENDING_APPROVAL",
                    "REJECTED", "PURCHASE", "SALE", "SALE_CANCEL", "ADJUSTMENT")) {
                assertThat(CsvTranslations.localize(Csv.row("status") + Csv.row(value), lang, null))
                        .isEqualTo(Csv.row(bundle.getString("header.status")) + Csv.row(bundle.getString("enum." + value)));
            }
        }
    }

    private MockMvc mvc() {
        PurchaseService service = mock(PurchaseService.class);
        when(service.exportCsv(null, null)).thenReturn(CSV);
        return MockMvcBuilders.standaloneSetup(new PurchaseController(service, mock(ConflictRetry.class))).build();
    }
}
