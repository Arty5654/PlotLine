import SwiftUI
import PhotosUI

struct ProfileView: View {
    @State private var username: String = UserDefaults.standard.string(forKey: "loggedInUsername") ?? "Guest"

    // profile fields
    @State private var displayName: String = ""
    
    /// nil until the user picks one, so an unset birthday is never saved as today
    @State private var birthday: Date?
    
    @State private var homeCity: String = ""

    /// the fields as last loaded or saved: Save Changes is on only when something differs (and not
    /// before the profile has loaded, so blank fields can't be saved over it)
    @State private var savedFields: ProfileFields?
    private var currentFields: ProfileFields {
        ProfileFields(name: displayName, birthday: birthday.map(formatDate), city: homeCity)
    }

    // image fields and overlay
    @State private var profileImageURL: URL?
    @State private var selectedImage: UIImage?
    @State private var uploadingPhoto = false
    @State private var choosingPhotoAction = false
    
    @State private var showingImagePicker = false
    @State private var showingChangePasswordSheet = false

    // for save changes animations
    @State private var isUploading = false
    @State private var showSuccessModal = false
    @State private var animateSuccess = false
    
    @State private var showingTrophyHall = false
    @State private var showingDeleteAccount = false
    @State private var confirmingSignOutEverywhere = false
    @State private var signOutEverywhereError: String?
    @State private var legalPage: LegalPage?

    @EnvironmentObject var session: AuthViewModel
    @Environment(\.dismiss) var dismiss // to close the sheet on signout

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: PLSpacing.lg) {
                    header

                    VStack(spacing: PLSpacing.sm) {
                        PLSectionHeader(title: "Profile")
                        VStack(spacing: 0) {
                            PLFieldRow(label: "Name", placeholder: "Your name", text: $displayName)
                            Divider()
                            PLFieldRow(label: "Home city", placeholder: "City", text: $homeCity)
                            Divider()
                            birthdayRow
                        }
                        .plCard()

                        Button(action: saveProfileChanges) {
                            ZStack {
                                Text("Save Changes").opacity(isUploading ? 0 : 1)
                                if isUploading { ProgressView().tint(.white) }
                            }
                        }
                        .buttonStyle(PrimaryButton(color: PLColor.success))
                        .disabled(isUploading || !ProfileFields.canSave(currentFields, saved: savedFields))
                        .padding(.top, 4)
                    }

                    VStack(spacing: PLSpacing.sm) {
                        PLSectionHeader(title: "Account")
                        VStack(spacing: 6) {
                            Button { showingTrophyHall = true } label: {
                                PLRow(icon: "trophy.fill", tint: .yellow, title: "Trophies")
                            }
                            Divider().padding(.leading, 42)
                            NavigationLink(destination: PaymentView()) {
                                PLRow(icon: "creditcard.fill", tint: PLColor.accent, title: "Membership & Billing")
                            }
                            Divider().padding(.leading, 42)
                            NavigationLink(destination: LinkedBanksView()) {
                                PLRow(icon: "building.columns.fill", tint: .green, title: "Linked Banks & Cards")
                            }
                            Divider().padding(.leading, 42)
                            Button { showingChangePasswordSheet = true } label: {
                                PLRow(icon: "lock.fill", tint: .gray, title: "Change Password")
                            }
                        }
                        .buttonStyle(.plain)
                        .plCard()
                    }

                    VStack(spacing: PLSpacing.sm) {
                        PLSectionHeader(title: "Security")
                        AppLockToggle()
                            .plCard()
                    }

                    VStack(spacing: PLSpacing.sm) {
                        PLSectionHeader(title: "Support")
                        VStack(spacing: 6) {
                            SupportRow(username: username)
                        }
                        .buttonStyle(.plain)
                        .plCard()
                        Text("Questions, problems or ideas? We read every email.")
                            .font(.caption)
                            .foregroundColor(PLColor.textSecondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 4)
                    }

                    VStack(spacing: PLSpacing.sm) {
                        PLSectionHeader(title: "Legal")
                        VStack(spacing: 6) {
                            Button { legalPage = .terms } label: {
                                PLRow(icon: "doc.text.fill", tint: .indigo, title: "Terms of Service")
                            }
                            Divider().padding(.leading, 42)
                            Button { legalPage = .privacy } label: {
                                PLRow(icon: "hand.raised.fill", tint: .teal, title: "Privacy Policy")
                            }
                        }
                        .buttonStyle(.plain)
                        .plCard()
                    }

                    VStack(spacing: PLSpacing.md) {
                        Button {
                            session.signOut()
                            dismiss()
                        } label: {
                            Label("Sign Out", systemImage: "rectangle.portrait.and.arrow.right")
                        }
                        .buttonStyle(OutlineButton(tint: PLColor.danger))

                        Button("Sign Out of All Devices") {
                            confirmingSignOutEverywhere = true
                        }
                        .font(.footnote.weight(.semibold))
                        .foregroundColor(PLColor.danger)

                        Button("Delete Account") {
                            showingDeleteAccount = true
                        }
                        .font(.footnote.weight(.semibold))
                        .foregroundColor(PLColor.danger)
                    }
                    .padding(.top, 4)
                }
                .padding(.horizontal, PLSpacing.lg)
                .padding(.vertical, PLSpacing.md)
            }
            .background(Color(.systemBackground))
            .navigationTitle("Profile")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
            }
        }
        // a picked photo is saved right away (it used to wait for Save Changes, and was lost without it)
        .onChange(of: selectedImage) { _, image in if image != nil { uploadPhoto() } }
        .onAppear {
            fetchProfileData()
        }
        .sheet(isPresented: $showingImagePicker) {
            ImagePicker(image: $selectedImage)
        }
        .fullScreenCover(isPresented: .constant(!session.isLoggedIn)) {
            AuthView()
        }
        .sheet(isPresented: $showingChangePasswordSheet) {
            ChangePasswordModalView(isPresented: $showingChangePasswordSheet)
                .environmentObject(session)
        }
        .confirmationDialog("Sign out of all devices?", isPresented: $confirmingSignOutEverywhere, titleVisibility: .visible) {
            Button("Sign Out Everywhere", role: .destructive) {
                Task {
                    if let error = await session.signOutEverywhere() {
                        signOutEverywhereError = error
                    } else {
                        dismiss()
                    }
                }
            }
            Button("Cancel", role: .cancel) { }
        } message: {
            Text("You'll be signed out of PlotLine on every phone and iPad, including this one. Use this if you lost a device or think someone else is signed in.")
        }
        .alert("Couldn't sign out everywhere", isPresented: Binding(get: { signOutEverywhereError != nil },
                                                                    set: { if !$0 { signOutEverywhereError = nil } })) {
            Button("OK", role: .cancel) { }
        } message: {
            Text(signOutEverywhereError ?? "")
        }
        .sheet(isPresented: $showingTrophyHall) {
            TrophyHallView(username: username)
        }
        .legalLinkSheet($legalPage)
        .sheet(isPresented: $showingDeleteAccount) {
            DeleteAccountView()
                .environmentObject(session)
        }
        .onChange(of: session.isLoggedIn) { _, loggedIn in
            if !loggedIn { dismiss() }
        }
        .overlay(
            Group {
                if showSuccessModal {
                    VStack(spacing: 8) {
                        Image(systemName: "checkmark.circle.fill")
                            .font(.system(size: 56))
                            .foregroundColor(PLColor.success)
                        Text("Saved!")
                            .font(.headline)
                    }
                    .padding(24)
                    .background(.regularMaterial)
                    .clipShape(RoundedRectangle(cornerRadius: 16))
                    .shadow(color: .black.opacity(0.15), radius: 12)
                    .scaleEffect(animateSuccess ? 1.0 : 0.8)
                    .animation(.spring(response: 0.3, dampingFraction: 0.6), value: animateSuccess)
                    .onAppear { animateSuccess = true }
                }
            }
        )
    }

    // photo (tap to change), name and @username
    private var header: some View {
        VStack(spacing: PLSpacing.sm) {
            // with a photo: change it or remove it; without one, straight to the picker
            Button {
                if selectedImage != nil || ProfileAPI.hasPhoto(profileImageURL) {
                    choosingPhotoAction = true
                } else {
                    showingImagePicker = true
                }
            } label: {
                ZStack(alignment: .bottomTrailing) {
                    Group {
                        if let selectedImage {
                            Image(uiImage: selectedImage).resizable().scaledToFill()
                        } else if let profileImageURL {
                            AsyncImage(url: profileImageURL) { phase in
                                if let image = phase.image {
                                    image.resizable().scaledToFill()
                                } else {
                                    avatarPlaceholder
                                }
                            }
                        } else {
                            avatarPlaceholder
                        }
                    }
                    .frame(width: 96, height: 96)
                    .clipShape(Circle())
                    .overlay(Circle().stroke(PLColor.cardBorder))
                    .overlay { if uploadingPhoto { ProgressView().controlSize(.large) } }

                    Image(systemName: "camera.fill")
                        .font(.caption.weight(.bold))
                        .foregroundColor(.white)
                        .frame(width: 30, height: 30)
                        .background(PLColor.accent)
                        .clipShape(Circle())
                        .overlay(Circle().stroke(Color(.systemBackground), lineWidth: 2))
                }
            }
            .accessibilityLabel("Change profile photo")
            .disabled(uploadingPhoto)
            .confirmationDialog("Profile Photo", isPresented: $choosingPhotoAction, titleVisibility: .hidden) {
                Button("Choose Photo") { showingImagePicker = true }
                Button("Remove Photo", role: .destructive) { removePhoto() }
                Button("Cancel", role: .cancel) { }
            }

            VStack(spacing: 2) {
                Text(displayName.isEmpty ? username : displayName)
                    .font(.title2.weight(.bold))
                Text("@\(username)")
                    .font(.subheadline)
                    .foregroundColor(PLColor.textSecondary)
            }
        }
        .padding(.top, PLSpacing.sm)
    }

    private var avatarPlaceholder: some View {
        ZStack {
            PLColor.surface
            Image(systemName: "person.fill")
                .font(.system(size: 40))
                .foregroundColor(Color(.tertiaryLabel))
        }
    }

    private var birthdayRow: some View {
        HStack {
            Text("Birthday").foregroundColor(PLColor.textPrimary)
            Spacer()
            if let picked = birthday {
                DatePicker("Birthday",
                           selection: Binding(get: { picked }, set: { birthday = $0 }),
                           in: ...Date(), displayedComponents: .date)
                    .labelsHidden()
                Button { birthday = nil } label: {
                    Image(systemName: "xmark.circle.fill").foregroundColor(Color(.tertiaryLabel))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Clear birthday")
            } else {
                // start the picker in a likely year instead of today
                Button("Add") { birthday = Calendar.current.date(byAdding: .year, value: -25, to: Date()) }
            }
        }
        .padding(.vertical, 2)
    }

    private func saveProfileChanges() {
        isUploading = true
        let fields = currentFields
        Task {
            do {
                try await ProfileAPI.saveProfile(username: self.username,
                                                 name: self.displayName,
                                                 birthday: self.birthday.map(formatDate),
                                                 city: self.homeCity)

                DispatchQueue.main.async {
                    savedFields = fields
                    showSuccessModal = true
                    isUploading = false
                    DispatchQueue.main.asyncAfter(deadline: .now() + 2.0) {
                        showSuccessModal = false
                        animateSuccess = false
                    }
                }
                print("Changes saved")
            } catch {
                isUploading = false
                AppBanner.report("save your profile", error, retry: { saveProfileChanges() })
            }
        }
    }

    private func uploadPhoto() {
        guard let image = selectedImage else { return }
        uploadingPhoto = true
        Task {
            do {
                let saved = try await ProfileAPI.uploadProfilePicture(image: image, username: self.username)
                await MainActor.run {
                    if let url = URL(string: saved) { self.profileImageURL = url }
                    uploadingPhoto = false
                }
            } catch {
                await MainActor.run { uploadingPhoto = false }
                AppBanner.report("save your profile photo", error, retry: { uploadPhoto() })
            }
        }
    }

    private func removePhoto() {
        uploadingPhoto = true
        Task {
            do {
                let address = try await ProfileAPI.removeProfilePicture(username: self.username)
                await MainActor.run {
                    selectedImage = nil
                    profileImageURL = URL(string: address)
                    uploadingPhoto = false
                }
            } catch {
                await MainActor.run { uploadingPhoto = false }
                AppBanner.report("remove your profile photo", error, retry: { removePhoto() })
            }
        }
    }

    private func formatDate(_ date: Date) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.string(from: date)
    }

    private func fetchProfileData() {
        Task {
            do {
                let profile = try await ProfileAPI.fetchProfile(username: self.username)
                let profilePicURL = try await ProfileAPI.getProfilePic(username: self.username)
                DispatchQueue.main.async {
                    self.displayName = profile.name ?? ""
                    self.birthday = parseDate(profile.birthday ?? "")
                    self.homeCity = profile.city ?? ""
                    self.savedFields = self.currentFields
                    if let urlString = profilePicURL, let url = URL(string: urlString) {
                        self.profileImageURL = url
                    }
                }
            } catch {
                AppBanner.report("load your profile", error, retry: { fetchProfileData() })
            }
        }
    }

    private func parseDate(_ dateString: String) -> Date? {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.date(from: dateString)
    }
}

/// Profile's editable fields, to tell whether anything changed since it was loaded or saved
struct ProfileFields: Equatable {
    var name: String
    var birthday: String?
    var city: String

    static func canSave(_ current: ProfileFields, saved: ProfileFields?) -> Bool {
        guard let saved else { return false }
        return current != saved
    }
}

// using swiftUI version of PHPicker
struct ImagePicker: UIViewControllerRepresentable {
    @Binding var image: UIImage?

    func makeCoordinator() -> Coordinator {
        Coordinator(self)
    }

    func makeUIViewController(context: Context) -> PHPickerViewController {
        var config = PHPickerConfiguration()
        config.selectionLimit = 1
        config.filter = .images

        let picker = PHPickerViewController(configuration: config)
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: PHPickerViewController, context: Context) {}

    class Coordinator: NSObject, PHPickerViewControllerDelegate {
        let parent: ImagePicker

        init(_ parent: ImagePicker) {
            self.parent = parent
        }

        func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
            picker.dismiss(animated: true)

            guard let provider = results.first?.itemProvider else { return }

            if provider.canLoadObject(ofClass: UIImage.self) {
                provider.loadObject(ofClass: UIImage.self) { image, _ in
                    DispatchQueue.main.async {
                        self.parent.image = image as? UIImage
                    }
                }
            }
        }
    }
}

struct Profile_preview: PreviewProvider {
    static var previews: some View {
        ProfileView()
            .environmentObject(AuthViewModel())
    }
}
