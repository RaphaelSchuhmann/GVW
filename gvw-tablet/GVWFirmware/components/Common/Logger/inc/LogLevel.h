#ifndef GVWFIRMWARE_LOGLEVEL_H
#define GVWFIRMWARE_LOGLEVEL_H

#include <string>

enum class LogLevel {
    DEBUG,
    INFO,
    WARNING,
    ERROR,
    FATAL
};

constexpr std::string logLevelToString(const LogLevel level) {
    switch (level) {
        case LogLevel::DEBUG: return "DEBUG";
        case LogLevel::INFO: return "INFO";
        case LogLevel::WARNING: return "WARNING";
        case LogLevel::ERROR: return "ERROR";
        case LogLevel::FATAL: return "FATAL";
    }
    return "UNKNOWN";
}

constexpr std::string logLevelToKernelPriority(const LogLevel level) {
    switch (level) {
        case LogLevel::DEBUG: return "<7>";
        case LogLevel::INFO: return "<6>";
        case LogLevel::WARNING: return "<4>";
        case LogLevel::ERROR: return "<3>";
        case LogLevel::FATAL: return "<2>";
    }
    return "<6>";
}

#endif //GVWFIRMWARE_LOGLEVEL_H
