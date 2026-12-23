package com.gvw.gvwbackend.model.helper;

import java.util.List;

/**
 * A subsection within a library PDF section.
 *
 * @param name subsection key derived from score IDs
 * @param scores score entries belonging to the subsection
 */
public record LibrarySubSection(String name, List<ScoreEntry> scores) {}
