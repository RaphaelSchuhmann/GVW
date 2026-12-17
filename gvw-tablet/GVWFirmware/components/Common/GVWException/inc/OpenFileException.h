#ifndef GVWFIRMWARE_OPENFILEEXCEPTION_H
#define GVWFIRMWARE_OPENFILEEXCEPTION_H
#include <exception>
#include <string>

class OpenFileException : public std::exception {
public:
    explicit OpenFileException(const std::string& message) : mMessage(message) {}

    const char* what() const noexcept override {
        return mMessage.c_str();
    }

private:
    std::string mMessage;
};

#endif //GVWFIRMWARE_OPENFILEEXCEPTION_H
