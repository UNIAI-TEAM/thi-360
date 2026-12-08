// Compile only in the disposable W5 app, never in a normal app or a release.
#import <UIKit/UIKit.h>

@interface SpeechReceiptProbe : NSObject @end
@implementation SpeechReceiptProbe
+ (void)load {
    dispatch_async(dispatch_get_main_queue(), ^{
        [NSNotificationCenter.defaultCenter addObserverForName:UIAccessibilityAnnouncementDidFinishNotification
            object:nil queue:NSOperationQueue.mainQueue usingBlock:^(NSNotification *note) {
            if (!UIAccessibilityIsVoiceOverRunning() || ![note.userInfo[UIAccessibilityAnnouncementKeyWasSuccessful] boolValue]) return;
            id raw = note.userInfo[UIAccessibilityAnnouncementKeyStringValue];
            NSString *spoken = [raw isKindOfClass:NSAttributedString.class] ? [raw string] : raw;
            if (![spoken isKindOfClass:NSString.class]) return;
            // Do not persist general speech, message text, identifiers, credentials, or paths.
            for (NSString *locale in @[@"vi", @"en"]) {
                NSString *path = [NSBundle.mainBundle pathForResource:locale ofType:@"lproj"];
                if (!path) continue;
                NSBundle *catalog = [NSBundle bundleWithPath:path];
                for (NSString *key in @[@"support.invalid", @"support.failed", @"support.recorded", @"support.newMessage"]) {
                    if (![[catalog localizedStringForKey:key value:nil table:@"Support"] isEqualToString:spoken]) continue;
                    NSURL *cache = [NSFileManager.defaultManager URLsForDirectory:NSCachesDirectory inDomains:NSUserDomainMask].firstObject;
                    NSURL *file = [cache URLByAppendingPathComponent:[NSString stringWithFormat:@"vo-%@-%@.json",locale,key]];
                    NSData *previous = [NSData dataWithContentsOfURL:file];
                    NSDictionary *prior = previous ? [NSJSONSerialization JSONObjectWithData:previous options:0 error:NULL] : nil;
                    NSDictionary *entry = @{@"key":key, @"locale":locale, @"completed":@YES, @"voiceOver":@YES,
                                            @"count":@([prior[@"count"] integerValue]+1),
                                            @"unixTime":@(NSDate.date.timeIntervalSince1970)};
                    [[NSJSONSerialization dataWithJSONObject:entry options:0 error:NULL] writeToURL:file atomically:YES];
                    return;
                }
            }
        }];
    });
}
@end
