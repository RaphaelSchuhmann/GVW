#include "../inc/LogWriter.h"

#include <chrono>
#include <iostream>
#include <fcntl.h>
#include <unistd.h>

LogWriter::LogWriter(std::deque<Log>& queue,
                     std::mutex& mutex,
                     std::condition_variable& condition,
                     bool& overflowDetected,
                     bool& stopping,
                     const LogTarget logTarget)
    : mLogQueue(queue),
      mQueueMutex(mutex),
      mQueueCondition(condition),
      mLogTarget(logTarget),
      mOverflowDetected(overflowDetected),
      mStopping(stopping) {
    initialize();
}

LogWriter::~LogWriter() {
    dispose();
}

void LogWriter::initialize() {
    mWorkerThread = std::thread(&LogWriter::run, this);

    if (mLogTarget == LogTarget::FILE) {
        openLogFile();
    }
}

void LogWriter::dispose() {
    {
        std::lock_guard lock{mQueueMutex};
        mStopping = true;
    }

    mQueueCondition.notify_one();

    if (mWorkerThread.joinable()) {
        mWorkerThread.join();
    }

    mLogFile.close();
}

bool LogWriter::openLogFile() {
    mLogFile.open("/var/log/gvw-firmware.log", std::ios::app);
    // TODO: Check if log file is open if not return false
    return true;
}

void LogWriter::setTarget(const LogTarget target) {
    switch (target) {
        case LogTarget::FILE:
            openLogFile();
            // TODO: Take openLogFile output and block updating log target if it is false
            break;
        case LogTarget::STDERR:
        case LogTarget::KERNEL:
            mLogFile = std::ofstream{};
            break;
    }

    mLogTarget = target;
}

void LogWriter::run() {
    while (true) {
        std::unique_lock lock(mQueueMutex);

        mQueueCondition.wait(lock, [logQueue = mLogQueue, stopping = mStopping] {
            return !logQueue.empty() || stopping;
        });

        if (mStopping && mLogQueue.empty()) {
            return;
        }

        Log log = std::move(mLogQueue.front());
        mLogQueue.pop_front();

        lock.unlock();

        writeLog(log);
    }
}

void LogWriter::writeLog(Log& log) {
    std::string logMessage = std::format("[{}] {:%Y-%m-%d %H:%M:%S} {}\n",
                                         logLevelToString(log.level),
                                         log.timestamp,
                                         log.message);

    switch (mLogTarget) {
        case LogTarget::KERNEL:
            internalWriteKernel(logMessage, logLevelToKernelPriority(log.level));
            break;
        case LogTarget::STDERR:
            internalWriteStdErr(logMessage);
            break;
        case LogTarget::FILE:
            internalWriteFile(logMessage);
            break;
    }
}

void LogWriter::internalWriteKernel(std::string& log, std::string kernelPriority) {
    const std::string kernelLog = std::format("{}{}", kernelPriority, log);

    if (const int fd = open("/dev/kmsg", O_WRONLY | O_CLOEXEC); fd >= 0) {
        write(fd, kernelLog.data(), kernelLog.size());
        close(fd);
    }
}

void LogWriter::internalWriteStdErr(std::string& log) {
    std::cerr << log;
}

void LogWriter::internalWriteFile(std::string& log) {
    // TODO: Check if log file is open if not log warning to a fall back
    mLogFile << log;
}
