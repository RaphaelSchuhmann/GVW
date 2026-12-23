package com.gvw.gvwbackend.model.helper;

import java.util.List;

/**
 * A top-level section in the library PDF, such as male or mixed choir.
 *
 * @param name display name of the section
 * @param subSections subsections grouped by score ID prefix
 */
public record LibrarySection(String name, List<LibrarySubSection> subSections) {}
