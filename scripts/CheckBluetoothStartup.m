// Exercise the real hint and retry paths without creating either radio manager.
#define main bluetoothHelperMain
#import "../desktop/native/Bluetooth.m"
#undef main

@interface TestRadio : Radio
@property BOOL allowed;
@property int starts;
@end

@implementation TestRadio
- (BOOL)authorized { return self.allowed; }
- (void)startManagers { self.starts++; }
@end

int main(void) {
    @autoreleasepool {
        background = YES;
        TestRadio *radio = [TestRadio new];
        [radio command:@"SET 0123456789A_b-CD peer"];
        [radio tick];
        if (radio.starts) return 1;
        radio.allowed = YES;
        [radio tick];
        if (radio.starts != 1) return 2;
        [radio command:@"SET 0123456789A_b-CD"];
        [radio tick];
        if (radio.starts != 1) return 3;
    }
    return 0;
}
