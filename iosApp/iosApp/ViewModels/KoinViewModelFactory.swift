import Foundation
import shared

/// Typed Koin resolution helper for ViewModels.
enum KoinViewModelFactory {


    static func resolve<T: AnyObject>(_ type: T.Type, name: String) -> T {
        guard let instance = AppleViewModels.shared.resolve(name: name) as? T else {
            fatalError("Koin could not resolve \(type)")
        }
        return instance
    }

    // MARK: - Convenience accessors

    static func homeViewModel() -> HomeViewModel {
        resolve(HomeViewModel.self, name: "HomeViewModel")
    }

    static func settingsViewModel() -> SettingsViewModel {
        resolve(SettingsViewModel.self, name: "SettingsViewModel")
    }

    static func channelsViewModel() -> ChannelsViewModel {
        resolve(ChannelsViewModel.self, name: "ChannelsViewModel")
    }

    static func detailViewModel() -> DetailViewModel {
        resolve(DetailViewModel.self, name: "DetailViewModel")
    }

    static func searchViewModel() -> SearchViewModel {
        resolve(SearchViewModel.self, name: "SearchViewModel")
    }

    static func watchlistViewModel() -> WatchlistViewModel {
        resolve(WatchlistViewModel.self, name: "WatchlistViewModel")
    }

    static func downloadViewModel() -> DownloadViewModel {
        resolve(DownloadViewModel.self, name: "DownloadViewModel")
    }

    static func calendarViewModel() -> CalendarViewModel {
        resolve(CalendarViewModel.self, name: "CalendarViewModel")
    }

    static func subscriptionViewModel() -> SubscriptionViewModel {
        resolve(SubscriptionViewModel.self, name: "SubscriptionViewModel")
    }

    static func addonViewModel() -> AddonViewModel {
        resolve(AddonViewModel.self, name: "AddonViewModel")
    }

    static func setupWizardViewModel() -> SetupWizardViewModel {
        resolve(SetupWizardViewModel.self, name: "SetupWizardViewModel")
    }

    static func setupWizardCoordinator() -> SetupWizardCoordinator {
        resolve(SetupWizardCoordinator.self, name: "SetupWizardCoordinator")
    }

    static func discoverViewModel() -> DiscoverViewModel {
        resolve(DiscoverViewModel.self, name: "DiscoverViewModel")
    }

    static func moodMatcherViewModel() -> MoodMatcherViewModel {
        resolve(MoodMatcherViewModel.self, name: "MoodMatcherViewModel")
    }

    static func statsViewModel() -> StatsViewModel {
        resolve(StatsViewModel.self, name: "StatsViewModel")
    }

    static func profileViewModel() -> ProfileViewModel {
        resolve(ProfileViewModel.self, name: "ProfileViewModel")
    }

    static func personViewModel() -> PersonViewModel {
        resolve(PersonViewModel.self, name: "PersonViewModel")
    }

    static func mdbListViewModel() -> MdbListViewModel {
        resolve(MdbListViewModel.self, name: "MdbListViewModel")
    }

    static func seeAllViewModel() -> SeeAllViewModel {
        resolve(SeeAllViewModel.self, name: "SeeAllViewModel")
    }

    static func downloadCatalogueViewModel() -> DownloadCatalogueViewModel {
        resolve(DownloadCatalogueViewModel.self, name: "DownloadCatalogueViewModel")
    }

    static func deviceGovernanceViewModel() -> DeviceGovernanceViewModel {
        resolve(DeviceGovernanceViewModel.self, name: "DeviceGovernanceViewModel")
    }

    static func pandaSetupViewModel() -> PandaSetupViewModel {
        resolve(PandaSetupViewModel.self, name: "PandaSetupViewModel")
    }

    static func nzbdavSetupViewModel() -> NzbdavSetupViewModel {
        resolve(NzbdavSetupViewModel.self, name: "NzbdavSetupViewModel")
    }

    static func secretsTransferSenderViewModel() -> SecretsTransferSenderViewModel {
        resolve(SecretsTransferSenderViewModel.self, name: "SecretsTransferSenderViewModel")
    }

    static func secretsTransferReceiverViewModel() -> SecretsTransferReceiverViewModel {
        resolve(SecretsTransferReceiverViewModel.self, name: "SecretsTransferReceiverViewModel")
    }
}
