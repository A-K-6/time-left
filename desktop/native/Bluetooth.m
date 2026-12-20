#import <Foundation/Foundation.h>
#import <CoreBluetooth/CoreBluetooth.h>
#import <CoreFoundation/CoreFoundation.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

// Only the service UUID goes in advertisements. A GATT read returns the current
// little-endian LE PSM and a rotating lookup hint. The parent authenticates TLS.
static NSString *const ServiceID = @"3a4026f1-8c43-4fc7-a849-3cc26a31ef61";
static NSString *const ChannelID = @"eafc69e7-9e97-42e5-8934-bb807782d02a";
static BOOL background;

static NSData *Record(CBL2CAPPSM psm, NSString *hint) {
    if (psm < 128 || psm > 255 || hint.length != 16) return nil;
    uint8_t prefix[] = { (uint8_t)psm, 0 };
    NSMutableData *data = [NSMutableData dataWithBytes:prefix length:2];
    NSData *value = [hint dataUsingEncoding:NSASCIIStringEncoding];
    if (!value) return nil;
    [data appendData:value];
    return data;
}

static NSString *Hint(NSData *record) {
    if (record.length != 18) return nil;
    const uint8_t *bytes = record.bytes;
    if (bytes[0] < 128 || bytes[1]) return nil;
    for (int i = 2; i < 18; i++) {
        uint8_t c = bytes[i];
        if (!((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') ||
              (c >= '0' && c <= '9') || c == '_' || c == '-')) return nil;
    }
    return [[NSString alloc] initWithBytes:bytes + 2 length:16 encoding:NSASCIIStringEncoding];
}

// One bounded buffer per direction. A later writable event drains a partial write.
// NSStream delegates and CoreBluetooth events all run on the main run loop.
static BOOL Pump(NSInputStream *input, NSOutputStream *output, NSMutableData *pending) {
    while (output.hasSpaceAvailable) {
        if (!pending.length) {
            if (!input.hasBytesAvailable) break;
            uint8_t bytes[4096];
            NSInteger n = [input read:bytes maxLength:sizeof(bytes)];
            if (n <= 0) return NO;
            [pending appendBytes:bytes length:(NSUInteger)n];
        }
        NSInteger n = [output write:pending.bytes maxLength:pending.length];
        if (n < 0) return NO;
        if (!n) break;
        [pending replaceBytesInRange:NSMakeRange(0, (NSUInteger)n) withBytes:NULL length:0];
    }
    return YES;
}

@interface Link : NSObject <NSStreamDelegate>
@property(nonatomic, strong) CBPeripheral *peer;
@property(nonatomic, strong) CBL2CAPChannel *channel;
@property(nonatomic, strong) NSInputStream *localIn;
@property(nonatomic, strong) NSOutputStream *localOut;
@property(nonatomic, strong) NSMutableData *toApp;
@property(nonatomic, strong) NSMutableData *toRadio;
@property(nonatomic, copy) void (^ended)(void);
- (void)close;
- (void)attach:(int)port cookie:(NSString *)cookie;
@end

@implementation Link
- (NSArray<NSStream *> *)streams {
    return _localIn && _localOut ? @[_channel.inputStream, _channel.outputStream, _localIn, _localOut] :
                                  @[_channel.inputStream, _channel.outputStream];
}

- (void)attach:(int)port cookie:(NSString *)cookie {
    if (_localIn || port <= 0 || port > 65535 || cookie.length != 36) return;
    CFReadStreamRef input = NULL;
    CFWriteStreamRef output = NULL;
    CFStreamCreatePairWithSocketToHost(NULL, CFSTR("127.0.0.1"), (UInt32)port, &input, &output);
    _localIn = CFBridgingRelease(input);
    _localOut = CFBridgingRelease(output);
    if (!_localIn || !_localOut) { [self close]; return; }
    // The local cookie never travels over Bluetooth.
    _toApp = [[cookie dataUsingEncoding:NSASCIIStringEncoding] mutableCopy];
    _toRadio = [NSMutableData data];
    for (NSStream *stream in self.streams) {
        stream.delegate = self;
        [stream scheduleInRunLoop:NSRunLoop.mainRunLoop forMode:NSDefaultRunLoopMode];
        [stream open];
    }
}

- (void)stream:(NSStream *)stream handleEvent:(NSStreamEvent)event {
    if (event == NSStreamEventErrorOccurred || event == NSStreamEventEndEncountered ||
        !Pump(_channel.inputStream, _localOut, _toApp) || !Pump(_localIn, _channel.outputStream, _toRadio)) {
        [self close];
    }
}

- (void)close {
    for (NSStream *stream in self.streams) {
        stream.delegate = nil;
        [stream removeFromRunLoop:NSRunLoop.mainRunLoop forMode:NSDefaultRunLoopMode];
        [stream close];
    }
    void (^done)(void) = _ended;
    _ended = nil;
    if (done) done();
}
@end

@interface Radio : NSObject <CBCentralManagerDelegate, CBPeripheralDelegate, CBPeripheralManagerDelegate>
- (void)readCommands:(id)unused;
- (void)command:(NSString *)line;
- (void)tick;
@end

@implementation Radio {
    CBCentralManager *_central;
    CBPeripheralManager *_peripheral;
    CBUUID *_serviceID, *_channelID;
    NSString *_hint, *_target, *_state;
    NSSet<NSString *> *_wanted;
    NSMutableDictionary<NSUUID *, NSDate *> *_attempts;
    NSMutableDictionary<NSString *, Link *> *_links;
    CBPeripheral *_candidate;
    CBL2CAPPSM _psm;
    BOOL _publishing, _hasService, _startingAd, _advertising;
    NSUInteger _serial;
    NSDate *_retry, *_probeDeadline;
}

- (instancetype)init {
    if ((self = [super init])) {
        _serviceID = [CBUUID UUIDWithString:ServiceID];
        _channelID = [CBUUID UUIDWithString:ChannelID];
        _attempts = [NSMutableDictionary dictionary];
        _links = [NSMutableDictionary dictionary];
    }
    return self;
}

- (void)state:(NSString *)status {
    if (![_state isEqualToString:status]) {
        _state = status;
        printf("STATE %s\n", status.UTF8String);
        fflush(stdout);
    }
}

- (void)finishProbe {
    CBPeripheral *peer = _candidate;
    _candidate = nil;
    _target = nil;
    if (peer) {
        peer.delegate = nil;
        if (_central.state == CBManagerStatePoweredOn) [_central cancelPeripheralConnection:peer];
    }
}

- (BOOL)authorized {
    return CBManager.authorization == CBManagerAuthorizationAllowedAlways;
}

- (void)startManagers {
    _central = [[CBCentralManager alloc] initWithDelegate:self queue:nil
        options:background ? @{CBCentralManagerOptionShowPowerAlertKey: @NO} : nil];
    _peripheral = [[CBPeripheralManager alloc] initWithDelegate:self queue:nil
        options:background ? @{CBPeripheralManagerOptionShowPowerAlertKey: @NO} : nil];
}

- (void)refresh {
    BOOL search = _wanted.count > 0;
    if (!_central) {
        if (!search) return;
        // Check again on the next tick if access changes while the app is hidden.
        // Creating a manager before authorization can display a permission prompt.
        if (background && ![self authorized]) {
            [self state:@"PERMISSION"];
            return;
        }
        [self startManagers];
        return; // CoreBluetooth calls back with the initial state.
    }
    BOOL scan = _central.state == CBManagerStatePoweredOn;
    BOOL publish = _peripheral.state == CBManagerStatePoweredOn;
    if (_candidate && (!search || _probeDeadline.timeIntervalSinceNow <= 0)) [self finishProbe];
    if (!search) {
        if (_central.isScanning) [_central stopScan];
        if (_advertising || _startingAd) [_peripheral stopAdvertising];
        _advertising = _startingAd = NO;
        [self state:@"READY"];
        return;
    }
    if (scan && !_central.isScanning) {
        [_central scanForPeripheralsWithServices:@[_serviceID]
            options:@{CBCentralManagerScanOptionAllowDuplicatesKey: @YES}];
    }
    if (publish && _retry.timeIntervalSinceNow <= 0) {
        if (!_psm && !_publishing) {
            _publishing = YES;
            [_peripheral publishL2CAPChannelWithEncryption:NO];
        } else if (_hasService && !_startingAd && !_advertising) {
            _startingAd = YES;
            [_peripheral startAdvertising:@{CBAdvertisementDataServiceUUIDsKey: @[_serviceID]}];
        }
    }
    if (scan) [self state:_advertising ? @"READY" : _publishing || _startingAd ? @"STARTING" : @"SCAN_ONLY"];
    else if (_advertising) [self state:@"RECEIVE_ONLY"];
    else if (_central.state == CBManagerStateUnauthorized || _peripheral.state == CBManagerStateUnauthorized)
        [self state:@"PERMISSION"];
    else if (_central.state == CBManagerStatePoweredOff) [self state:@"POWERED_OFF"];
    else if (_central.state == CBManagerStateUnsupported) [self state:@"UNAVAILABLE"];
    else [self state:@"STARTING"];
}

- (void)tick {
    for (NSUUID *key in _attempts.allKeys) {
        if (_attempts[key].timeIntervalSinceNow <= 0) [_attempts removeObjectForKey:key];
    }
    [self refresh];
}

- (void)command:(NSString *)line {
    NSArray<NSString *> *parts = [line componentsSeparatedByString:@" "];
    if (parts.count < 2) return;
    if ([parts[0] isEqualToString:@"SET"]) {
        _hint = parts[1];
        _wanted = [NSSet setWithArray:[parts subarrayWithRange:NSMakeRange(2, parts.count - 2)]];
        [self refresh];
    } else if ([parts[0] isEqualToString:@"DROP"]) {
        [_links[parts[1]] close];
    } else if (parts.count == 4 && [parts[0] isEqualToString:@"PIPE"]) {
        [_links[parts[1]] attach:parts[2].intValue cookie:parts[3]];
    }
}

- (void)readCommands:(id)unused {
    char *line = NULL;
    size_t capacity = 0;
    ssize_t n;
    while ((n = getline(&line, &capacity, stdin)) > 0) {
        @autoreleasepool {
            if (line[n - 1] == '\n') line[n - 1] = 0;
            NSString *text = [NSString stringWithUTF8String:line];
            if (text) [self performSelectorOnMainThread:@selector(command:) withObject:text waitUntilDone:YES];
        }
    }
    free(line);
    exit(0);
}

- (void)accept:(CBL2CAPChannel *)channel peer:(CBPeripheral *)peer hint:(NSString *)hint {
    if (!channel || !_wanted.count || _links.count >= 19) {
        [channel.inputStream close];
        [channel.outputStream close];
        if (peer && _central.state == CBManagerStatePoweredOn) [_central cancelPeripheralConnection:peer];
        return;
    }
    NSString *key = [NSString stringWithFormat:@"%lu", (unsigned long)++_serial];
    Link *link = [Link new];
    link.peer = peer;
    link.channel = channel;
    _links[key] = link;
    __weak Radio *owner = self;
    link.ended = ^{
        Radio *radio = owner;
        if (!radio) return;
        [radio->_links removeObjectForKey:key];
        if (peer && radio->_central.state == CBManagerStatePoweredOn) [radio->_central cancelPeripheralConnection:peer];
    };
    printf("LINK %s %s\n", key.UTF8String, hint.UTF8String);
    fflush(stdout);
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, 8 * NSEC_PER_SEC), dispatch_get_main_queue(), ^{
        Link *pending = self->_links[key];
        if (pending && !pending.localIn) [pending close];
    });
}

- (void)centralManagerDidUpdateState:(CBCentralManager *)central {
    if (central.state != CBManagerStatePoweredOn) {
        [self finishProbe];
        [_attempts removeAllObjects];
        for (Link *link in _links.allValues) if (link.peer) [link close];
    }
    [self refresh];
}

- (void)centralManager:(CBCentralManager *)central didDiscoverPeripheral:(CBPeripheral *)peer
     advertisementData:(NSDictionary *)data RSSI:(NSNumber *)rssi {
    if (!_wanted.count || _candidate || _attempts[peer.identifier] || _attempts.count >= 64) return;
    for (Link *link in _links.allValues) if ([link.peer.identifier isEqual:peer.identifier]) return;
    _attempts[peer.identifier] = [NSDate dateWithTimeIntervalSinceNow:20];
    _probeDeadline = [NSDate dateWithTimeIntervalSinceNow:15];
    _candidate = peer;
    peer.delegate = self;
    [central connectPeripheral:peer options:nil];
}

- (void)centralManager:(CBCentralManager *)central didConnectPeripheral:(CBPeripheral *)peer {
    if (_candidate == peer) [peer discoverServices:@[_serviceID]];
    else if (central.state == CBManagerStatePoweredOn) [central cancelPeripheralConnection:peer];
}

- (void)centralManager:(CBCentralManager *)central didFailToConnectPeripheral:(CBPeripheral *)peer error:(NSError *)error {
    if (_candidate == peer) [self finishProbe];
}

- (void)centralManager:(CBCentralManager *)central didDisconnectPeripheral:(CBPeripheral *)peer error:(NSError *)error {
    if (_candidate == peer) [self finishProbe];
    for (Link *link in _links.allValues) if (link.peer == peer) [link close];
}

- (void)peripheral:(CBPeripheral *)peer didDiscoverServices:(NSError *)error {
    if (peer != _candidate) return;
    if (!error) for (CBService *service in peer.services) {
        if ([service.UUID isEqual:_serviceID]) {
            [peer discoverCharacteristics:@[_channelID] forService:service];
            return;
        }
    }
    [self finishProbe];
}

- (void)peripheral:(CBPeripheral *)peer didDiscoverCharacteristicsForService:(CBService *)service error:(NSError *)error {
    if (peer != _candidate) return;
    if (!error) for (CBCharacteristic *item in service.characteristics) {
        if ([item.UUID isEqual:_channelID]) { [peer readValueForCharacteristic:item]; return; }
    }
    [self finishProbe];
}

- (void)peripheral:(CBPeripheral *)peer didUpdateValueForCharacteristic:(CBCharacteristic *)item error:(NSError *)error {
    if (peer != _candidate || _target) return;
    NSString *target = error || ![item.UUID isEqual:_channelID] ? nil : Hint(item.value);
    if (!target || ![_wanted containsObject:target]) { [self finishProbe]; return; }
    _target = target;
    [peer openL2CAPChannel:((const uint8_t *)item.value.bytes)[0]];
}

- (void)peripheral:(CBPeripheral *)peer didOpenL2CAPChannel:(CBL2CAPChannel *)channel error:(NSError *)error {
    if (error || peer != _candidate || !_target || ![_wanted containsObject:_target]) {
        [channel.inputStream close];
        [channel.outputStream close];
        if (_candidate == peer) [self finishProbe];
        return;
    }
    NSString *target = _target;
    _candidate = nil;
    _target = nil;
    [self accept:channel peer:peer hint:target];
}

- (void)peripheralManagerDidUpdateState:(CBPeripheralManager *)manager {
    if (manager.state != CBManagerStatePoweredOn) {
        _psm = 0;
        _retry = nil;
        _publishing = _hasService = _advertising = _startingAd = NO;
        for (Link *link in _links.allValues) if (!link.peer) [link close];
    }
    [self refresh];
}

- (void)peripheralManager:(CBPeripheralManager *)manager didPublishL2CAPChannel:(CBL2CAPPSM)psm error:(NSError *)error {
    if (error || !Record(psm, _hint)) {
        if (!error) [manager unpublishL2CAPChannel:psm];
        _publishing = NO;
        _retry = [NSDate dateWithTimeIntervalSinceNow:30];
        [self refresh];
        return;
    }
    _psm = psm;
    CBMutableService *service = [[CBMutableService alloc] initWithType:_serviceID primary:YES];
    service.characteristics = @[[[CBMutableCharacteristic alloc] initWithType:_channelID
        properties:CBCharacteristicPropertyRead value:nil permissions:CBAttributePermissionsReadable]];
    [manager addService:service];
}

- (void)peripheralManager:(CBPeripheralManager *)manager didAddService:(CBService *)service error:(NSError *)error {
    _publishing = NO;
    _hasService = !error;
    if (error) {
        [manager unpublishL2CAPChannel:_psm];
        _psm = 0;
        _retry = [NSDate dateWithTimeIntervalSinceNow:30];
    }
    [self refresh];
}

- (void)peripheralManagerDidStartAdvertising:(CBPeripheralManager *)manager error:(NSError *)error {
    _startingAd = NO;
    _advertising = !error;
    if (error) _retry = [NSDate dateWithTimeIntervalSinceNow:30];
    [self refresh];
}

- (void)peripheralManager:(CBPeripheralManager *)manager didReceiveReadRequest:(CBATTRequest *)request {
    NSData *data = Record(_psm, _hint);
    if (![request.characteristic.UUID isEqual:_channelID] || !_wanted.count || !data) {
        [manager respondToRequest:request withResult:CBATTErrorReadNotPermitted];
    } else if (request.offset > data.length) {
        [manager respondToRequest:request withResult:CBATTErrorInvalidOffset];
    } else {
        request.value = [data subdataWithRange:NSMakeRange(request.offset, data.length - request.offset)];
        [manager respondToRequest:request withResult:CBATTErrorSuccess];
    }
}

- (void)peripheralManager:(CBPeripheralManager *)manager didOpenL2CAPChannel:(CBL2CAPChannel *)channel error:(NSError *)error {
    if (!error) [self accept:channel peer:nil hint:@"-"];
}
@end

// Package smoke test runs without creating any CoreBluetooth objects or requesting permission.
static int checkTransport(void) {
    NSString *hint = @"0123456789A_b-CD";
    NSData *record = Record(201, hint);
    if (![Hint(record) isEqualToString:hint] || Hint(Record(127, hint)) || Hint(Record(201, @"0123456789A_b-C!"))) return 1;
    NSInputStream *source = [NSInputStream inputStreamWithData:record];
    NSOutputStream *sink = [NSOutputStream outputStreamToMemory];
    [source open];
    [sink open];
    NSMutableData *buffer = [NSMutableData data];
    BOOL valid = Pump(source, sink, buffer) && [[sink propertyForKey:NSStreamDataWrittenToMemoryStreamKey] isEqual:record];
    [source close];
    [sink close];
    return valid ? 0 : 1;
}

int main(int argc, const char **argv) {
    @autoreleasepool {
        if (argc == 2 && !strcmp(argv[1], "--check")) return checkTransport();
        background = argc == 2 && !strcmp(argv[1], "--background");
        Radio *radio = [Radio new];
        [NSTimer scheduledTimerWithTimeInterval:5 repeats:YES block:^(NSTimer *timer) { [radio tick]; }];
        [NSThread detachNewThreadSelector:@selector(readCommands:) toTarget:radio withObject:nil];
        [NSRunLoop.mainRunLoop run];
    }
    return 0;
}
