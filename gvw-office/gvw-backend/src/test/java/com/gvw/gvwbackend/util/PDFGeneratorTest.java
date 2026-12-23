package com.gvw.gvwbackend.util;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class PDFGeneratorTest {

  private final PDFGenerator pdfGenerator = new PDFGenerator();

  @Test
  void generatePdf_ValidHtml_ReturnsPdfDocument() throws IOException {
    ByteArrayOutputStream result =
        pdfGenerator.generatePdf("<html><body><h1>Test PDF</h1></body></html>");

    assertNotNull(result);
    assertTrue(result.size() > 0);
    assertArrayEquals(new byte[] {'%', 'P', 'D', 'F'}, Arrays.copyOf(result.toByteArray(), 4));
  }

  @Test
  void generatePdf_EmptyHtml_ThrowsRuntimeException() {
    assertThrows(RuntimeException.class, () -> pdfGenerator.generatePdf(""));
  }
}
