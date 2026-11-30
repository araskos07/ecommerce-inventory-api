package com.araskos.ecommerce;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Runs helpers of the browser app with Node.js (src/test/js/app-helpers.test.mjs).
 * Skipped where Node.js is not installed; GitHub's Ubuntu runners have it.
 */
class BrowserHelpersTests {

    private static final String SCRIPT = "src/test/js/app-helpers.test.mjs";
    private static final String APP = "src/main/resources/static/js/app.js";

    @Test
    void customerLifetimeValueCoversEveryOrderNotJustOnePage() throws Exception {
        runCheck("customer-totals");
    }

    @Test
    void shelfMapWorksForEveryCategoryName() throws Exception {
        runCheck("shelf-aisles");
    }

    @Test
    void shortcutLabelsUseCtrlOutsideApplePlatforms() throws Exception {
        runCheck("shortcut-modifier");
    }

    @Test
    void csvExportNeutralisesCellsThatSpreadsheetsWouldRunAsFormulas() throws Exception {
        runCheck("csv-cells");
    }

    @Test
    void assistantStreamParserHandlesEverySplitAndLineEnding() throws Exception {
        runCheck("sse-parser");
    }

    @Test
    void assistantAnswersRenderAsEscapedMarkdownWithAppLinksOnly() throws Exception {
        runCheck("markdown-safe");
    }

    @Test
    void assistantRefusalsReplaceTheAnswerAndOnlyOwnQuestionsAreResent() throws Exception {
        runCheck("assistant-refusal");
    }

    private static void runCheck(String name) throws Exception {
        assumeTrue(nodeAvailable(), "Node.js is not installed");
        Process process = new ProcessBuilder("node", SCRIPT, APP, name).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as(output).isZero();
        assertThat(output).contains("ok " + name);
    }

    private static boolean nodeAvailable() {
        try {
            Process process = new ProcessBuilder("node", "--version").redirectErrorStream(true).start();
            process.getInputStream().readAllBytes();
            return process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }
}
