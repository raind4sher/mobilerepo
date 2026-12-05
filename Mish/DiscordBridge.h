#import <Foundation/Foundation.h>

NS_ASSUME_NONNULL_BEGIN

@interface DiscordBridge : NSObject
+ (void)start;      // log in + connect to Discord
+ (void)tick;       // pump SDK callbacks (call ~10x/sec)
+ (void)nowPlaying:(NSString *)title
            artist:(NSString *)artist
             album:(NSString *)album
        artworkURL:(nullable NSString *)artworkURL
           startMs:(uint64_t)startMs
             endMs:(uint64_t)endMs;
+ (void)clear;      // stop showing activity
+ (BOOL)isReady;
@end

NS_ASSUME_NONNULL_END
