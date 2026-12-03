package org.oops.vivonet;

interface INetworkModeService {
    int[] getActiveSlots();
    long getSupportedMask(int slot);
    long getAllowedMask(int slot);
    boolean setAllowedMask(int slot, long mask);
}
