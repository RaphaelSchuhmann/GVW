#ifndef GVWFIRMWARE_GVWEXCEPTION_H
#define GVWFIRMWARE_GVWEXCEPTION_H
#include <exception>
#include <string>
#include <utility>

class GVWException : public std::exception {
public:
    explicit GVWException(std::string message) : mMessage(std::move(message)) {
    }

    [[nodiscard]] const char* what() const noexcept override {
        return mMessage.c_str();
    }

private:
    std::string mMessage;
};

#endif //GVWFIRMWARE_GVWEXCEPTION_H
