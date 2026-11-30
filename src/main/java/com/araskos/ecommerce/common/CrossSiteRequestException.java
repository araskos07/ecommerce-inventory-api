package com.araskos.ecommerce.common;

/** A cookie-authenticated request that did not come from the application's own page; answered with 403. */
public class CrossSiteRequestException extends RuntimeException {
    public CrossSiteRequestException() {
        super("This request must come from the Depotly page");
    }
}
