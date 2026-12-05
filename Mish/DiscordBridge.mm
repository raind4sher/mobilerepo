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
    if (status != errSecSuccess) NSLog(@"[Discord] keychain save failed: %d", (int)status);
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
                NSLog(@"[Discord] update token failed: %s", result.Error().c_str());
                return;
            }
            if (connect) gClient->Connect();
        });
}

static void StartAuthorizeFlow(void) {
    auto verifier = gClient->CreateAuthorizationCodeVerifier();

    discordpp::AuthorizationArgs args{};
    args.SetClientId(kAppId);
    args.SetScopes(discordpp::Client::GetDefaultPresenceScopes());
    args.SetCodeChallenge(verifier.Challenge());

    gClient->Authorize(args,
        [verifier](discordpp::ClientResult result, std::string code, std::string redirectUri) {
            if (!result.Successful()) {
                NSLog(@"[Discord] authorize failed: %s", result.Error().c_str());
                return;
            }
            gClient->GetToken(kAppId, code, verifier.Verifier(), redirectUri,
                [](discordpp::ClientResult result, std::string accessToken,
                   std::string refreshToken, discordpp::AuthorizationTokenType tokenType,
                   int32_t expiresIn, std::string scopes) {
                    if (!result.Successful()) {
                        NSLog(@"[Discord] token failed: %s", result.Error().c_str());
                        return;
                    }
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
                NSLog(@"[Discord] refresh failed: %s", result.Error().c_str());
                DeleteTokens();
                StartAuthorizeFlow();
                return;
            }
            SaveTokens(accessToken, refreshToken, expiresIn);
            ConnectWithToken(accessToken, connect);
        });
}

@implementation DiscordBridge

+ (void)start {
    if (gClient) {
        // signed out earlier this session: log in again
        if (gSignedOut) { gSignedOut = false; StartAuthorizeFlow(); }
        return;
    }
    gSignedOut = false;

    gClient = std::make_shared<discordpp::Client>();
    gClient->SetApplicationId(kAppId);

    gClient->AddLogCallback([](std::string message, discordpp::LoggingSeverity severity) {
        NSLog(@"[Discord] %s", message.c_str());
    }, discordpp::LoggingSeverity::Info);

    gClient->SetStatusChangedCallback(
        [](discordpp::Client::Status status, discordpp::Client::Error error, int32_t detail) {
            gConnected = (status == discordpp::Client::Status::Ready);
            NSLog(@"[Discord] status: %s", discordpp::Client::StatusToString(status).c_str());
        });

    // token is about to expire while we're connected: swap in a fresh one
    gClient->SetTokenExpirationCallback([](discordpp::AuthorizationTokenType) {
        NSDictionary *saved = LoadTokens();
        RefreshOrReauthorize(saved[@"refresh"], false);
    });

    NSDictionary *saved = LoadTokens();
    NSString *access = saved[@"access"];
    double expiresAt = [saved[@"expiresAt"] doubleValue];

    if (access.length > 0 && expiresAt > [[NSDate date] timeIntervalSince1970] + 300) {
        ConnectWithToken(std::string(access.UTF8String), true);   // saved token still good
    } else if ([saved[@"refresh"] length] > 0) {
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

    gClient->UpdateRichPresence(activity, [](discordpp::ClientResult result) {
        if (!result.Successful()) NSLog(@"[Discord] presence failed: %s", result.Error().c_str());
    });
}

+ (void)clear {
    if (!Usable()) return;
    gClient->ClearRichPresence();
}

@end