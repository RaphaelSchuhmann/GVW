package com.gvw.gvwbackend.model.helper;

import java.util.List;

/**
 * Hierarchical data structure used to render the library PDF export.
 *
 * @param sections top-level choir sections included in the PDF
 */
public record LibraryData(List<LibrarySection> sections) {}
