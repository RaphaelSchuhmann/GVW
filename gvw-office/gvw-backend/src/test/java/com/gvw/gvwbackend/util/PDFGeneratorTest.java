package com.gvw.gvwbackend.util;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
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
  void generatePdf_CyrillicAndCjkText_PreservesCharacters() throws IOException {
    String html =
        "<html><head><style>body { font-family: 'Roboto', 'Droid Sans Fallback', sans-serif; }</style></head>"
            + "<body><p>Привет мир</p><p>こんにちは世界</p><p>你好世界</p></body></html>";

    ByteArrayOutputStream result = pdfGenerator.generatePdf(html);

    try (PDDocument document = Loader.loadPDF(result.toByteArray())) {
      String text = new PDFTextStripper().getText(document);

      assertTrue(text.contains("Привет мир"));
      assertTrue(text.contains("こんにちは世界"));
      assertTrue(text.contains("你好世界"));
    }
  }

  @Test
  void generatePdf_EmptyHtml_ThrowsRuntimeException() {
    assertThrows(RuntimeException.class, () -> pdfGenerator.generatePdf(""));
  }
}
