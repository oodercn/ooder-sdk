package net.ooder.annotation.spi;

public interface NlpComponentRegistry {

    String getNlpComponentClassName(String componentType);

    Class<?> getNlpComponentClass(String componentType);

    default int getPriority() {
        return 100;
    }
}
