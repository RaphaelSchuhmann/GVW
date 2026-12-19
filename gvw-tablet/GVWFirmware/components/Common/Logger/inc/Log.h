#ifndef GVWFIRMWARE_LOG_H
#define GVWFIRMWARE_LOG_H

#include <chrono>
#include <string>

#include "LogLevel.h"

struct Log {
    LogLevel level = LogLevel::INFO;
    std::string message;
    std::chrono::zoned_time<std::chrono::milliseconds> timestamp;
};

enum class LogTarget {
    KERNEL,
    STDERR,
    FILE
};

#endif //GVWFIRMWARE_LOG_H
