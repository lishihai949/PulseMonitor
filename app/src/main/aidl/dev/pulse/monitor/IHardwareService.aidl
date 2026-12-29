package dev.pulse.monitor;

interface IHardwareService {
    void destroy() = 16777114;
    String sampleHardware() = 1;
}
