package com.gvw.gvwbackend.util;

import com.openhtmltopdf.extend.FSSupplier;
import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.FontStyle;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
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
    registerFonts(builder);
    builder.withHtmlContent(html, null);
    builder.toStream(out);
    builder.run();

    log.debug("Pdf generation finished");
    return out;
  }

  /**
   * Registers the bundled fonts used for PDF text rendering.
   *
   * @param builder renderer builder to configure
   */
  private void registerFonts(PdfRendererBuilder builder) {
    builder.useFont(
        classpathFont("limn/fonts/Roboto-Regular.ttf"), "Roboto", 400, FontStyle.NORMAL, true);
    builder.useFont(
        classpathFont("limn/fonts/Roboto-Bold.ttf"), "Roboto", 700, FontStyle.NORMAL, true);
    builder.useFont(
        classpathFont("fonts/DroidSansFallbackFull.ttf"),
        "Droid Sans Fallback",
        400,
        FontStyle.NORMAL,
        true);
  }

  /**
   * Creates a supplier for a font resource on the classpath.
   *
   * @param path classpath path of the font resource
   * @return font stream supplier
   */
  private FSSupplier<InputStream> classpathFont(String path) {
    return () -> {
      InputStream stream = PDFGenerator.class.getClassLoader().getResourceAsStream(path);
      if (stream == null) {
        throw new IllegalStateException("Font resource not found: " + path);
      }
      return stream;
    };
  }
}
