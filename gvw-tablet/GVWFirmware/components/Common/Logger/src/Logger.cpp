#include <algorithm>

#include "../inc/Logger.h"

Logger::Logger(const LogTarget logTarget)
    : mLogWriter(mLogQueue, mQueueMutex, mQueueCondition, mOverflowDetected, mStopping, logTarget) {
}

Logger::~Logger() {
    {
        std::lock_guard lock{mQueueMutex};
        mStopping = true;
    }

    mQueueCondition.notify_one();
}

void Logger::log(const LogLevel level, const std::string& message) {
    if (message.empty()) {
        return;
    }

    const auto now = std::chrono::zoned_time{
        std::chrono::current_zone(),
        std::chrono::floor<std::chrono::milliseconds>(std::chrono::system_clock::now())
    };

    Log log{.level = level, .message = message, .timestamp = now};

    std::lock_guard lock{mQueueMutex};

    if (mLogQueue.size() >= MAX_QUEUE_SIZE) {
        mOverflowDetected = true;

        if (level < LogLevel::WARNING) {
            return;
        }

        const auto it = std::ranges::find_if(mLogQueue, [](const Log& entry) {
            return entry.level < LogLevel::WARNING;
        });

        if (it == mLogQueue.end()) {
            return;
        }

        mLogQueue.erase(it);
    }

    mLogQueue.push_back(std::move(log));
    mQueueCondition.notify_one();
}
