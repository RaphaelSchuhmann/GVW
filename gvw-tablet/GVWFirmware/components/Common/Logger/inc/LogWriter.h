#ifndef GVWFIRMWARE_LOGWRITER_H
#define GVWFIRMWARE_LOGWRITER_H

#include <condition_variable>
#include <deque>
#include <fstream>
#include <mutex>

#include "Log.h"

class LogWriter {
public:
    LogWriter(std::deque<Log>& queue,
              std::mutex& mutex,
              std::condition_variable& condition,
              bool& overflowDetected,
              bool& mStopping,
              LogTarget logTarget);

    ~LogWriter();

    void setTarget(LogTarget target);

private:
    void run();
    void writeLog(const Log& log);

    void initialize();
    void dispose();

    static void internalWriteKernel(const std::string& log, const std::string& kernelPriority);
    static void internalWriteStdErr(const std::string& log);
    void internalWriteFile(const std::string& log);
    void openLogFile();

private:
    // TODO: Imo this should come from the config -> will be implemented later when config manager exists
    const std::string cLogDirectory{ "/var/log/" };

    std::ofstream mLogFile;

    std::deque<Log>& mLogQueue;
    std::mutex& mQueueMutex;
    std::condition_variable& mQueueCondition;

    LogTarget mLogTarget;
    std::mutex mLogTargetMutex;

    bool& mOverflowDetected;
    bool& mStopping;

    std::thread mWorkerThread;
};

#endif //GVWFIRMWARE_LOGWRITER_H
