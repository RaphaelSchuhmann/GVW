package com.gvw.gvwbackend.model.helper;

/**
 * A single score entry rendered in the library PDF.
 *
 * @param id score identifier
 * @param name score title
 * @param type localized score type or category
 * @param artist score artist
 */
public record ScoreEntry(String id, String name, String type, String artist) {}
