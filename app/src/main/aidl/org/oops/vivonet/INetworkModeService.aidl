package org.oops.vivonet;

interface INetworkModeService {
    // Explicit ids keep the existing wire codes (the AIDL compiler numbers
    // unannotated methods from 0).
    int[] getActiveSlots() = 0;
    long getSupportedMask(int slot) = 1;
    long getAllowedMask(int slot) = 2;
    boolean setAllowedMask(int slot, long mask) = 3;
    // Reserved by Shizuku (USER_SERVICE_TRANSACTION_destroy, wire code 16777115):
    // the service process must exit when the server removes the record.
    void destroy() = 16777114;
}
