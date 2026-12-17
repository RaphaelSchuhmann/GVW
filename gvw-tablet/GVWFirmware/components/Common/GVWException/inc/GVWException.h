#ifndef GVWFIRMWARE_GVWEXCEPTION_H
#define GVWFIRMWARE_GVWEXCEPTION_H
#include <exception>
#include <string>

class GVWException : public std::exception {
public:
    explicit GVWException(const std::string& message) : mMessage(message) {}

    [[nodiscard]] const char* what() const noexcept override {
        return mMessage.c_str();
    }
private:
    std::string mMessage;
};

#endif //GVWFIRMWARE_GVWEXCEPTION_H
