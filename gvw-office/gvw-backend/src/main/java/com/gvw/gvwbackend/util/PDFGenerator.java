package com.gvw.gvwbackend.util;

import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

@Component
public class PDFGenerator {
  private static final Logger log = LoggerFactory.getLogger(PDFGenerator.class);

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
