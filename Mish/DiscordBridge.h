#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

@interface DiscordBridge : NSObject
+ (void)start;
+ (void)tick;
+ (BOOL)isReady;
+ (BOOL)hasSavedLogin;
+ (void)signOut;
+ (void)nowPlaying:(NSString *)title
            artist:(NSString *)artist
             album:(NSString *)album
        artworkURL:(nullable NSString *)artworkURL
           startMs:(uint64_t)startMs
             endMs:(uint64_t)endMs;
+ (void)clear;
/// Status and recent events, shown on the About screen for debugging.
+ (NSString *)statusText;
+ (NSString *)logText;
@end

NS_ASSUME_NONNULL_END
