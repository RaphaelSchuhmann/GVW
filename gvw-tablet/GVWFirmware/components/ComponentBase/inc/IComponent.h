#ifndef GVWFIRMWARE_ICOMPONENT_H
#define GVWFIRMWARE_ICOMPONENT_H

class IComponent {
public:
    virtual ~IComponent() = default;

    virtual void initialize() = 0;
};

#endif //GVWFIRMWARE_ICOMPONENT_H
