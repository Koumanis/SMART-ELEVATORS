package gr.aueb.dmst.ui;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TerminalUITest {

    private final ByteArrayOutputStream outCaptor = new ByteArrayOutputStream();
    private final ByteArrayOutputStream errCaptor = new ByteArrayOutputStream();
    private final PrintStream originalOut = System.out;
    private final PrintStream originalErr = System.err;

    @BeforeEach
    void setUpStreams() {
        System.setOut(new PrintStream(outCaptor, true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(errCaptor, true, StandardCharsets.UTF_8));
    }

    @AfterEach
    void restoreStreams() {
        System.setOut(originalOut);
        System.setErr(originalErr);
    }

    @Test
    void testTerminalUIInstantiation() {
        TerminalUI ui = new TerminalUI();
        assertNotNull(ui, "Η κλάση TerminalUI πρέπει να αρχικοποιείται κανονικά");
    }

    @Test
    void testDashboardHtmlFileExists() {
        File dashboardFile = new File("src/main/resources/web/index.html");
        assertTrue(dashboardFile.exists() && dashboardFile.isFile(),
                "Το αρχείο src/main/resources/web/index.html που ανοίγει το TerminalUI πρέπει να υπάρχει");
    }

    @Test
    void testMainPrintsBannerAndConnectionInfo() {
        assertDoesNotThrow(() -> TerminalUI.main(new String[]{}),
                "Η εκτέλεση της TerminalUI.main δεν πρέπει να πετάει εξαίρεση");

        String output = outCaptor.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("SKYLINE TOWER"),
                "Η έξοδος πρέπει να εμφανίζει το banner SKYLINE TOWER");
        assertTrue(output.contains("http://localhost:8080/"),
                "Η έξοδος πρέπει να εμφανίζει το URL του server (http://localhost:8080/)");
        assertTrue(output.contains("index.html"),
                "Η έξοδος πρέπει να εμφανίζει τη διαδρομή του index.html");
    }
}
