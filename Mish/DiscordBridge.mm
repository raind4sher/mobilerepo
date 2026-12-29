#import "DiscordBridge.h"
#import <Security/Security.h>

#define DISCORDPP_IMPLEMENTATION
#include "discordpp.h"
#include <memory>
#include <string>

static const uint64_t kAppId = 1526800456377040896ULL;
static std::shared_ptr<discordpp::Client> gClient;
static bool gConnected = false;
static bool gSignedOut = false;

static bool Usable(void) { return gClient && gConnected && !gSignedOut; }

// MARK: Diagnostics
static NSMutableArray<NSString *> *gLogLines;
static NSString *gStatusText = @"Off";

static void LogLine(NSString *message) {
    NSLog(@"[Discord] %@", message);
    static NSDateFormatter *fmt;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        fmt = [[NSDateFormatter alloc] init];
        fmt.dateFormat = @"HH:mm:ss";
    });
    if (!gLogLines) gLogLines = [NSMutableArray array];
    @synchronized (gLogLines) {
        [gLogLines addObject:[NSString stringWithFormat:@"%@ %@", [fmt stringFromDate:[NSDate date]], message]];
        while (gLogLines.count > 10) [gLogLines removeObjectAtIndex:0];
    }
}

static void SetStatus(NSString *status) {
    gStatusText = status;
}

// MARK: Keychain
static NSString *const kService = @"dev.mish.player.discord";
static NSString *const kAccount = @"tokens";

static NSMutableDictionary *KeychainQuery(void) {
    return [@{ (__bridge id)kSecClass: (__bridge id)kSecClassGenericPassword,
               (__bridge id)kSecAttrService: kService,
               (__bridge id)kSecAttrAccount: kAccount } mutableCopy];
}

static void SaveTokens(const std::string &access, const std::string &refresh, int32_t expiresIn) {
    NSDictionary *dict = @{ @"access": @(access.c_str()),
                            @"refresh": @(refresh.c_str()),
                            @"expiresAt": @([[NSDate date] timeIntervalSince1970] + expiresIn) };
    NSData *data = [NSJSONSerialization dataWithJSONObject:dict options:0 error:nil];
    if (!data) return;

    NSMutableDictionary *query = KeychainQuery();
    SecItemDelete((__bridge CFDictionaryRef)query);
    query[(__bridge id)kSecValueData] = data;
    query[(__bridge id)kSecAttrAccessible] = (__bridge id)kSecAttrAccessibleAfterFirstUnlock;
    OSStatus status = SecItemAdd((__bridge CFDictionaryRef)query, NULL);
    if (status != errSecSuccess) {
        LogLine([NSString stringWithFormat:@"keychain save failed: %d", (int)status]);
    }
}

static NSDictionary *LoadTokens(void) {
    NSMutableDictionary *query = KeychainQuery();
    query[(__bridge id)kSecReturnData] = @YES;
    query[(__bridge id)kSecMatchLimit] = (__bridge id)kSecMatchLimitOne;
    CFTypeRef result = NULL;
    if (SecItemCopyMatching((__bridge CFDictionaryRef)query, &result) != errSecSuccess || !result) {
        return nil;
    }
    NSData *data = (__bridge_transfer NSData *)result;
    return [NSJSONSerialization JSONObjectWithData:data options:0 error:nil];
}

static void DeleteTokens(void) {
    SecItemDelete((__bridge CFDictionaryRef)KeychainQuery());
}

// MARK: Auth flow
static void ConnectWithToken(const std::string &accessToken, bool connect) {
    gClient->UpdateToken(discordpp::AuthorizationTokenType::Bearer, accessToken,
        [connect](discordpp::ClientResult result) {
            if (!result.Successful()) {
                LogLine([NSString stringWithFormat:@"update token failed: %s", result.Error().c_str()]);
                SetStatus([NSString stringWithFormat:@"Update token failed: %s", result.Error().c_str()]);
                return;
            }
            LogLine(@"Token updated");
            if (connect) {
                SetStatus(@"Connecting");
                gClient->Connect();
            }
        });
}

static void StartAuthorizeFlow(void) {
    SetStatus(@"Waiting for Discord login");
    LogLine(@"Starting Discord login");
    auto verifier = gClient->CreateAuthorizationCodeVerifier();

    discordpp::AuthorizationArgs args{};
    args.SetClientId(kAppId);
    args.SetScopes(discordpp::Client::GetDefaultPresenceScopes());
    args.SetCodeChallenge(verifier.Challenge());

    gClient->Authorize(args,
        [verifier](discordpp::ClientResult result, std::string code, std::string redirectUri) {
            if (!result.Successful()) {
                LogLine([NSString stringWithFormat:@"authorize failed: %s", result.Error().c_str()]);
                SetStatus([NSString stringWithFormat:@"Login failed: %s", result.Error().c_str()]);
                return;
            }
            LogLine(@"Authorized, getting token");
            gClient->GetToken(kAppId, code, verifier.Verifier(), redirectUri,
                [](discordpp::ClientResult result, std::string accessToken,
                   std::string refreshToken, discordpp::AuthorizationTokenType tokenType,
                   int32_t expiresIn, std::string scopes) {
                    if (!result.Successful()) {
                        LogLine([NSString stringWithFormat:@"token failed: %s", result.Error().c_str()]);
                        SetStatus([NSString stringWithFormat:@"Token failed: %s", result.Error().c_str()]);
                        return;
                    }
                    LogLine(@"Got token");
                    SaveTokens(accessToken, refreshToken, expiresIn);
                    ConnectWithToken(accessToken, true);
                });
        });
}

static void RefreshOrReauthorize(NSString *refresh, bool connect) {
    if (refresh.length == 0) { StartAuthorizeFlow(); return; }

    gClient->RefreshToken(kAppId, std::string(refresh.UTF8String),
        [connect](discordpp::ClientResult result, std::string accessToken,
                  std::string refreshToken, discordpp::AuthorizationTokenType tokenType,
                  int32_t expiresIn, std::string scopes) {
            if (!result.Successful()) {
                LogLine([NSString stringWithFormat:@"refresh failed: %s", result.Error().c_str()]);
                DeleteTokens();
                StartAuthorizeFlow();
                return;
            }
            SaveTokens(accessToken, refreshToken, expiresIn);
            ConnectWithToken(accessToken, connect);
        });
}

@implementation DiscordBridge

+ (NSString *)statusText {
    return gStatusText ?: @"Off";
}

+ (NSString *)logText {
    if (!gLogLines) return @"";
    @synchronized (gLogLines) {
        return [gLogLines componentsJoinedByString:@"\n"];
    }
}

+ (void)start {
    if (gClient) {
        // signed out earlier this session: log in again
        if (gSignedOut) { gSignedOut = false; StartAuthorizeFlow(); }
        return;
    }
    gSignedOut = false;
    SetStatus(@"Starting");

    gClient = std::make_shared<discordpp::Client>();
    gClient->SetApplicationId(kAppId);

    gClient->AddLogCallback([](std::string message, discordpp::LoggingSeverity severity) {
        NSLog(@"[Discord sdk] %s", message.c_str());
    }, discordpp::LoggingSeverity::Warning);

    gClient->SetStatusChangedCallback(
        [](discordpp::Client::Status status, discordpp::Client::Error error, int32_t detail) {
            gConnected = (status == discordpp::Client::Status::Ready);
            NSString *line = [NSString stringWithFormat:@"status: %s (error: %s %d)",
                              discordpp::Client::StatusToString(status).c_str(),
                              discordpp::Client::ErrorToString(error).c_str(), detail];
            LogLine(line);
            if (gConnected) {
                SetStatus(@"Ready");
            } else if (error != discordpp::Client::Error::None) {
                SetStatus([NSString stringWithFormat:@"%s: %s",
                           discordpp::Client::StatusToString(status).c_str(),
                           discordpp::Client::ErrorToString(error).c_str()]);
            } else {
                SetStatus([NSString stringWithFormat:@"%s",
                           discordpp::Client::StatusToString(status).c_str()]);
            }
        });

    // token is about to expire while we're connected: swap in a fresh one
    gClient->SetTokenExpirationCallback([]() {
        NSDictionary *saved = LoadTokens();
        RefreshOrReauthorize(saved[@"refresh"], false);
    });

    NSDictionary *saved = LoadTokens();
    NSString *access = saved[@"access"];
    double expiresAt = [saved[@"expiresAt"] doubleValue];

    if (access.length > 0 && expiresAt > [[NSDate date] timeIntervalSince1970] + 300) {
        LogLine(@"Using saved login");
        ConnectWithToken(std::string(access.UTF8String), true);   // saved token still good
    } else if ([saved[@"refresh"] length] > 0) {
        LogLine(@"Refreshing saved login");
        RefreshOrReauthorize(saved[@"refresh"], true);            // expired: refresh it
    } else {
        StartAuthorizeFlow();                                     // first time
    }
}

+ (void)tick { discordpp::RunCallbacks(); }

+ (BOOL)isReady { return Usable(); }

+ (BOOL)hasSavedLogin { return LoadTokens() != nil; }

+ (void)signOut {
    if (gClient && gConnected) gClient->ClearRichPresence();
    gSignedOut = true;
    DeleteTokens();
    SetStatus(@"Off");
    LogLine(@"Disconnected");
}

+ (void)nowPlaying:(NSString *)title
            artist:(NSString *)artist
             album:(NSString *)album
        artworkURL:(NSString *)artworkURL
           startMs:(uint64_t)startMs
             endMs:(uint64_t)endMs {
    if (!Usable()) return;

    discordpp::Activity activity;
    activity.SetType(discordpp::ActivityTypes::Listening);
    activity.SetDetails(std::string(title.UTF8String ?: ""));
    activity.SetState(std::string(artist.UTF8String ?: ""));

    discordpp::ActivityTimestamps ts;
    ts.SetStart(startMs);
    ts.SetEnd(endMs);
    activity.SetTimestamps(ts);

    discordpp::ActivityAssets assets;
    if (artworkURL.length > 0) {
        assets.SetLargeImage(std::string(artworkURL.UTF8String));
    }
    if (album.length > 0 && ![album isEqualToString:@"Unknown Album"]) {
        assets.SetLargeText(std::string(album.UTF8String));
    }
    activity.SetAssets(assets);

    LogLine([NSString stringWithFormat:@"Presence: %@ - %@%@", title, artist,
             artworkURL.length > 0 ? [NSString stringWithFormat:@" (art: %@)", artworkURL] : @" (no art)"]);
    gClient->UpdateRichPresence(activity, [](discordpp::ClientResult result) {
        if (!result.Successful()) {
            LogLine([NSString stringWithFormat:@"presence failed: %s", result.Error().c_str()]);
            SetStatus([NSString stringWithFormat:@"Presence failed: %s", result.Error().c_str()]);
        }
    });
}

+ (void)clear {
    if (!Usable()) return;
    gClient->ClearRichPresence();
}

@end
