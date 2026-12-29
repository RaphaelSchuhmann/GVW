package com.gvw.gvwbackend.model.helper;

import lombok.Getter;

@Getter
public enum Database {
  USERS("users"),
  MEMBERS("members"),
  EVENTS("events"),
  REPORTS("reports"),
  APP_SETTINGS("app_settings"),
  EMERGENCY_TOKEN("emergency_token"),
  LIBRARY("library"),
  HELP_CENTER("help_center"),
  FEEDBACKS("feedbacks"),
  BUG_REPORTS("bug_reports"),
  SCORE_ID_COUNTERS("score_id_counters"),
  DEPLOYMENTS("deployments"),
  AUTH_STATE("auth_state");

  private final String databaseName;

  Database(String databaseName) {
    this.databaseName = databaseName;
  }
}
