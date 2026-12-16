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

    void writeLog(Log& log);

    void initialize();

    void dispose();

    static void internalWriteKernel(std::string& log, std::string kernelPriority);

    static void internalWriteStdErr(std::string& log);

    void internalWriteFile(std::string& log);

    bool openLogFile();

private:
    std::ofstream mLogFile;

    std::deque<Log>& mLogQueue;
    std::mutex& mQueueMutex;
    std::condition_variable& mQueueCondition;
    LogTarget mLogTarget;

    bool& mOverflowDetected;
    bool& mStopping;

    std::thread mWorkerThread;
};

#endif //GVWFIRMWARE_LOGWRITER_H
