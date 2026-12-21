#import <AppKit/AppKit.h>
#include <stdio.h>
#include <stdlib.h>

// This accessory only sees the public labels and actions for one timer revision.
// The parent owns all storage, validation, alerts and clock calculations.
@interface TimerPanel : NSObject
- (void)readFrames:(id)unused;
@end

@implementation TimerPanel {
    NSStatusItem *_item;
    NSMenu *_menu;
    NSMenuItem *_status;
    NSNumber *_token;
}

- (instancetype)init {
    if ((self = [super init])) {
        _item = [[NSStatusBar systemStatusBar] statusItemWithLength:NSVariableStatusItemLength];
        _item.button.image = [NSImage imageWithSystemSymbolName:@"timer" accessibilityDescription:@"Time Left"];
        _item.button.imagePosition = NSImageLeft;
        _item.button.font = [NSFont monospacedDigitSystemFontOfSize:13 weight:NSFontWeightMedium];
        _menu = [[NSMenu alloc] initWithTitle:@"Time Left"];
        _menu.autoenablesItems = NO;
        _status = [[NSMenuItem alloc] initWithTitle:@"" action:NULL keyEquivalent:@""];
        _status.enabled = NO;
        _item.menu = _menu;
    }
    return self;
}

- (void)choose:(NSMenuItem *)sender {
    NSString *command = sender.representedObject;
    puts(command.UTF8String);
    fflush(stdout);
}

- (void)display:(NSDictionary *)frame {
    NSString *label = frame[@"label"];
    _item.button.title = label.length ? [@" " stringByAppendingString:label] : @"";
    _item.button.toolTip = frame[@"status"];
    _status.title = frame[@"status"];
    if ([_token isEqualToNumber:frame[@"token"]]) return;
    BOOL first = _token == nil;
    _token = frame[@"token"];
    [_menu removeAllItems];
    [_menu addItem:_status];
    NSDictionary *actions = frame[@"actions"];
    for (NSString *key in @[@"REMINDER_DONE", @"NEXT", @"PLAN", @"PAUSE", @"RESUME", @"EXTEND", @"STOP",
                            @"DONE", @"SHOW", @"MINI", @"OFF", @"QUIT"]) {
        NSString *title = actions[key];
        if (!title) continue;
        if ([key isEqualToString:@"SHOW"] || [key isEqualToString:@"OFF"]) {
            [_menu addItem:[NSMenuItem separatorItem]];
        }
        NSMenuItem *entry = [[NSMenuItem alloc] initWithTitle:title action:@selector(choose:) keyEquivalent:@""];
        entry.target = self;
        entry.representedObject = [NSString stringWithFormat:@"%@ %@", _token, key];
        [_menu addItem:entry];
    }
    if (first) {
        puts("READY");
        fflush(stdout);
    }
}

- (void)readFrames:(id)unused {
    (void)unused;
    char *line = NULL;
    size_t capacity = 0;
    ssize_t length;
    while ((length = getline(&line, &capacity, stdin)) > 0) {
        @autoreleasepool {
            NSData *data = [NSData dataWithBytes:line length:(NSUInteger)length];
            NSDictionary *frame = [NSJSONSerialization JSONObjectWithData:data options:0 error:NULL];
            if (!frame) break;
            [self performSelectorOnMainThread:@selector(display:) withObject:frame waitUntilDone:YES];
        }
    }
    free(line);
    [NSApp performSelectorOnMainThread:@selector(terminate:) withObject:nil waitUntilDone:NO];
}
@end

int main(void) {
    @autoreleasepool {
        NSApplication *app = [NSApplication sharedApplication];
        [app setActivationPolicy:NSApplicationActivationPolicyAccessory];
        TimerPanel *panel = [[TimerPanel alloc] init];
        [NSThread detachNewThreadSelector:@selector(readFrames:) toTarget:panel withObject:nil];
        [app run];
    }
    return 0;
}
