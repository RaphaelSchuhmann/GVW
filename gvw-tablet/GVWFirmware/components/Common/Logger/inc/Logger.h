#ifndef GVWFIRMWARE_LOGGER_H
#define GVWFIRMWARE_LOGGER_H

#include <condition_variable>
#include <string>

#include "Log.h"
#include "LogWriter.h"

class Logger {
public:
    explicit Logger(LogTarget logTarget);

    ~Logger();

    void log(LogLevel level, const std::string& message);

private:
    static constexpr size_t MAX_QUEUE_SIZE = 200;

    std::mutex mQueueMutex;
    std::deque<Log> mLogQueue;
    std::condition_variable mQueueCondition;

    bool mOverflowDetected = false;
    bool mStopping = false;

    LogWriter mLogWriter;
};

#endif //GVWFIRMWARE_LOGGER_H
