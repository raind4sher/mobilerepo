#import "DiscordBridge.h"
#define DISCORDPP_IMPLEMENTATION
#include "discordpp.h"
#include <memory>
#include <string>

static const uint64_t kAppId = 1526800456377040896ULL;
static std::shared_ptr<discordpp::Client> gClient;
static bool gConnected = false;

@implementation DiscordBridge

+ (void)start {
    if (gClient) return;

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
                    gClient->UpdateToken(discordpp::AuthorizationTokenType::Bearer, accessToken,
                        [](discordpp::ClientResult result) {
                            if (result.Successful()) gClient->Connect();
                        });
                });
        });
}

+ (void)tick {
    discordpp::RunCallbacks();
}

+ (BOOL)isReady { return gConnected; }

+ (void)nowPlaying:(NSString *)title
            artist:(NSString *)artist
             album:(NSString *)album
        artworkURL:(NSString *)artworkURL
           startMs:(uint64_t)startMs
             endMs:(uint64_t)endMs {
    if (!gClient || !gConnected) return;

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
    if (!gClient || !gConnected) return;
    gClient->ClearRichPresence();
}

@end
