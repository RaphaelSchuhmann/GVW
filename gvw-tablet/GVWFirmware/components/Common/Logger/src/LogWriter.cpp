#include <chrono>
#include <iostream>
#include <fcntl.h>
#include <unistd.h>

#include "../inc/LogWriter.h"

#include <cstring>

#include "../../GVWException/inc/OpenFileException.h"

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
    if (mLogTarget == LogTarget::FILE) {
        try {
            openLogFile();
        } catch (const OpenFileException& exception) {
            setTarget(LogTarget::STDERR);
            internalWriteStdErr(std::format("Failed to change log target: {}\n", exception.what()));
        }
    }

    mWorkerThread = std::thread(&LogWriter::run, this);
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

void LogWriter::openLogFile() {
    mLogFile.open(cLogFilePath, std::ios::app);
    if (!mLogFile.is_open() || !mLogFile) {
        throw OpenFileException("Failed to open log file at path: " + cLogFilePath);
    }
}

void LogWriter::setTarget(const LogTarget target) {
    std::lock_guard lock{mLogTargetMutex};

    try {
        switch (target) {
            case LogTarget::FILE:
                openLogFile();
                break;
            case LogTarget::STDERR:
            case LogTarget::KERNEL:
                mLogFile.close();
                break;
        }
        mLogTarget = target;
    } catch (const OpenFileException& exception) {
        internalWriteStdErr(std::format("Failed to change log target: {}\n", exception.what()));
    }
}

void LogWriter::run() {
    while (true) {
        std::unique_lock lock(mQueueMutex);

        mQueueCondition.wait(lock, [this] {
            return !mLogQueue.empty() || mStopping;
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

void LogWriter::writeLog(const Log& log) {
    const std::string logMessage = std::format("[{}] {:%Y-%m-%d %H:%M:%S} {}\n",
                                         logLevelToString(log.level),
                                         log.timestamp,
                                         log.message);

    std::lock_guard lock{ mLogTargetMutex };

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

void LogWriter::internalWriteKernel(const std::string& log, const std::string& kernelPriority) {
    const std::string kernelLog = std::format("{}{}", kernelPriority, log);

    if (const int fd = open("/dev/kmsg", O_WRONLY | O_CLOEXEC); fd >= 0) {
        ssize_t bytesWritten = write(fd, kernelLog.data(), kernelLog.size());

        if (bytesWritten < 0) {
            std::cerr << "Failed to write to kernel log: " << strerror(errno) << std::endl;
        } else if (bytesWritten != static_cast<ssize_t>(kernelLog.size())) {
            std::cerr << "Partial write to kernel log: " << bytesWritten << "/" << kernelLog.size() << " bytes" <<
                    std::endl;
        }

        close(fd);
    }
}

void LogWriter::internalWriteStdErr(const std::string& log) {
    std::cerr << log;
}

void LogWriter::internalWriteFile(const std::string& log) {
    if (!mLogFile.is_open()) {
        setTarget(LogTarget::STDERR);
        internalWriteStdErr(log);
        return;
    }

    mLogFile << log;

    if (!mLogFile) {
        mLogFile.close();
        setTarget(LogTarget::STDERR);
        internalWriteStdErr(log);
    }
}
