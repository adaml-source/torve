import SwiftUI

extension View {
    @ViewBuilder func appleAlert<Actions: View, Message: View>(_ title: String, isPresented: Binding<Bool>,
        @ViewBuilder actions: () -> Actions, @ViewBuilder message: () -> Message) -> some View {
        #if os(tvOS)
        appleConfirmationDialog(title, isPresented: isPresented, titleVisibility: .visible, actions: actions, message: message)
        #else
        self.alert(title, isPresented: isPresented, actions: actions, message: message)
        #endif
    }
    func appleConfirmationDialog<Actions: View>(_ title: String, isPresented: Binding<Bool>, titleVisibility: Visibility = .automatic,
        @ViewBuilder actions: () -> Actions) -> some View {
        appleConfirmationDialog(title, isPresented: isPresented, titleVisibility: titleVisibility, actions: actions, message: { EmptyView() })
    }
    @ViewBuilder func appleConfirmationDialog<Actions: View, Message: View>(_ title: String, isPresented: Binding<Bool>, titleVisibility: Visibility = .automatic,
        @ViewBuilder actions: () -> Actions, @ViewBuilder message: () -> Message) -> some View {
        #if os(tvOS)
        let buttons = actions(), detail = message()
        self.sheet(isPresented: isPresented) {
            VStack(alignment: .leading, spacing: TVLayout.contentGap) {
                Text(LocalizedStringKey(title)).font(AppleTypography.title2)
                detail.font(AppleTypography.body).foregroundStyle(AppleAccessTheme.muted)
                    .lineLimit(nil).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                buttons
            }.padding(TVLayout.pageInset).frame(maxWidth: 1000, alignment: .leading)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .foregroundStyle(AppleAccessTheme.text).background(AppleAccessTheme.background.ignoresSafeArea())
                .buttonStyle(TVConfirmationActionStyle(presented: isPresented))
                .onExitCommand { isPresented.wrappedValue = false }
        }
        #else
        self.confirmationDialog(title, isPresented: isPresented, titleVisibility: titleVisibility, actions: actions, message: message)
        #endif
    }
}

#if os(tvOS)
private struct TVConfirmationActionStyle: PrimitiveButtonStyle {
    @Binding var presented: Bool
    func makeBody(configuration: Configuration) -> some View {
        Button(role: configuration.role) {
            configuration.trigger()
            presented = false
        } label: { configuration.label }
            .buttonStyle(TVSettingsButtonStyle())
    }
}
#endif
