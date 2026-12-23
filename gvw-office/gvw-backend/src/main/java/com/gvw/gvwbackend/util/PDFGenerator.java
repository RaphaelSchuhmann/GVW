package com.gvw.gvwbackend.util;

import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Utility component for rendering HTML content into PDF documents. */
@Slf4j
@Component
public class PDFGenerator {
  /**
   * Generates a PDF document from the provided HTML content.
   *
   * @param html HTML content to render
   * @return output stream containing the generated PDF
   * @throws IOException if PDF generation fails
   * @throws RuntimeException if the HTML content cannot be rendered
   */
  public ByteArrayOutputStream generatePdf(String html) throws IOException {
    log.debug("Generating pdf from html");
    ByteArrayOutputStream out = new ByteArrayOutputStream();

    PdfRendererBuilder builder = new PdfRendererBuilder();
    builder.withHtmlContent(html, null);
    builder.toStream(out);
    builder.run();

    log.debug("Pdf generation finished");
    return out;
  }
}
