import SwiftUI
import FirebaseCore
import FirebaseAuth
import FirebaseAppCheck
import FirebaseMessaging
import FirebaseFunctions
import CoreLocation
import MapKit
import UserNotifications

final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey:Any]? = nil) -> Bool {
        guard Bundle.main.path(forResource:"GoogleService-Info", ofType:"plist") != nil else { return true }
        #if targetEnvironment(simulator)
        AppCheck.setAppCheckProviderFactory(AppCheckDebugProviderFactory())
        #endif
        FirebaseApp.configure()
        application.registerForRemoteNotifications()
        return true
    }
}

struct Assignment: Codable, Identifiable {
    let schoolId, role, school: String
    var id: String { schoolId + ":" + role }
}
struct Matches: Codable { let roles: [Assignment] }
struct Feed: Codable { let trips: [Trip] }
struct Trip: Codable, Identifiable {
    let id, plate, bus, coordinator: String
    let tracking: Tracking?
    let students: [Rider]
    let alerts: [Notice]
}
struct Notice: Codable, Identifiable {
    let id,type: String
    let acknowledged: Bool
}
struct Rider: Codable, Identifiable {
    let id,name,state,check: String
    let version: Int
}
struct Position: Codable {
    let lat,lng,at: Double
    let source: String
    var point: CLLocationCoordinate2D { .init(latitude:lat,longitude:lng) }
}
struct Stop: Codable, Identifiable {
    let id,name: String
    let lat,lng: Double
    let minutes: Int?
}
struct Line: Codable { let role,en,sw: String; let at: Double }
struct Tracking: Codable {
    let fix: Position?
    let stops:[Stop]
    let messages:[Line]
    let fresh,canMessage:Bool
    let thresholds:[Int]
}

@MainActor
final class Session: NSObject, ObservableObject, CLLocationManagerDelegate {
    @Published var connected = false
    @Published var loggedIn = false
    @Published var verification = ""
    @Published var roles = [Assignment]()
    @Published var selected:Assignment?
    @Published var trips = [Trip]()
    @Published var notice = ""
    @Published var sharing:String?
    @Published var sw=false
    private let gps=CLLocationManager()
    private var lastSent=Date.distantPast
    private var lastSuccess=Date.distantPast
    private var sending=false
    func start() async {
        guard FirebaseApp.app() != nil else { notice="Add the staging Firebase configuration in Xcode."; return }
        connected=true
        if Auth.auth().currentUser != nil { await match() }
    }
    func sendCode(_ number:String) async {
        do {
            let phone=number.replacingOccurrences(of:" ",with:"")
            let normalized=phone.hasPrefix("0") ? "+254"+String(phone.dropFirst()) : phone
            verification=try await PhoneAuthProvider.provider().verifyPhoneNumber(normalized,uiDelegate:nil)
            notice=""
        } catch { notice="Could not send SMS. Check your number and retry." }
    }
    func signIn(_ code:String) async {
        do {
            let proof=PhoneAuthProvider.provider().credential(withVerificationID:verification,verificationCode:code)
            _=try await Auth.auth().signIn(with:proof)
            await match()
        } catch { notice="Check the code or request another SMS." }
    }
    private func request(_ name:String,_ payload:[String:Any]) async throws -> Data {
        let result=try await Functions.functions(region:"us-central1").httpsCallable(name).call(payload)
        return try JSONSerialization.data(withJSONObject:result.data)
    }
    func match() async {
        guard let user=Auth.auth().currentUser else { return }
        loggedIn=true
        do {
            let data=try await request("schoolIdentity",["action":"match"])
            guard Auth.auth().currentUser?.uid==user.uid else { return }
            roles=try JSONDecoder().decode(Matches.self,from:data).roles
            notice=roles.isEmpty ? "Ask your school to check your phone assignment." : ""
            if roles.count==1 { choose(roles.first) }
            _=try? await UNUserNotificationCenter.current().requestAuthorization(options:[.alert,.sound,.badge])
        } catch { notice="Could not verify school access. Sign in again." }
    }
    func choose(_ assignment:Assignment?) {
        stop()
        trips=[]
        selected=assignment
    }
    func signOut() {
        choose(nil)
        try? Auth.auth().signOut()
        verification="";roles=[];loggedIn=false;notice=""
    }
    func checkout(_ invoice:String? = nil, amount:Int = 0, mode:String = "") async -> String? {
        guard let school=selected,school.role=="parent" else {return nil}
        var payload:[String:Any]=["schoolId":school.schoolId,"role":"parent","action":"fees"]
        if let invoice {
            payload["action"]="checkout"
            payload["invoice"]=invoice
            payload["amount"]=amount
            payload["mode"]=mode
        }
        guard let data=try? await request("transportCheckout",payload),selected?.id==school.id,
              let response=try? JSONSerialization.jsonObject(with:data) as? [String:Any],
              let provider=response["mode"] as? String,["sandbox","live"].contains(provider) else {return nil}
        if invoice==nil {return provider}
        guard mode==provider else {return nil}
        return response["url"] as? String
    }
    func fees() async -> FamilyStatement? {
        guard let school = selected, school.role == "parent" else { return nil }
        let payload = ["action":"fees", "schoolId":school.schoolId, "role":school.role]
        guard let data = try? await request("schoolTrips",payload), selected?.id == school.id else { return nil }
        return try? JSONDecoder().decode(FamilyStatement.self,from:data)
    }
    func schedule(_ input:[String:Any]?=nil) async -> Schedule? {
        guard let school=selected,school.role=="parent" else {return nil}
        let base=["schoolId":school.schoolId,"role":"parent"]
        do {
            if var fields=input {
                fields["schoolId"]=school.schoolId
                fields["role"]="parent"
                _=try await request("schoolTrips",fields)
                guard selected?.id==school.id else {return nil}
                notice="Absence saved"
                await fetch()
            }
            let data=try await request("schoolTrips",base.merging(["action":"schedule"]){_,new in new})
            guard selected?.id==school.id else {return nil}
            return try JSONDecoder().decode(Schedule.self,from:data)
        } catch {notice="Check your dates and refresh notices before retrying.";return nil}
    }
    func fetch() async {
        guard let school=selected else { return }
        do {
            var payload:[String:Any]=["schoolId":school.schoolId,"role":school.role,"action":"list"]
            if let device=try? await Messaging.messaging().token() { payload["device"]=device }
            let data=try await request("schoolTrips",payload)
            guard selected?.id==school.id else {return}
            let current=try JSONDecoder().decode(Feed.self,from:data).trips
            if let sharing {
                let old=trips.first(where:{$0.id==sharing})
                if !current.contains(where:{$0.id==sharing && $0.bus==old?.bus}) {stop()}
            }
            trips=current
            if notice.hasPrefix("Offline") { notice="" }
        } catch {
            guard selected?.id==school.id else {return}
            if [7,16].contains((error as NSError).code) { choose(nil); notice="Access unavailable. Refresh assignments." }
            else { notice="Offline or unavailable. Last received trip data shown." }
        }
    }
    func post(_ trip:Trip,_ op:String,_ fields:[String:Any]=[:]) async {
        guard let s=selected else {return}
        var body=fields
        body["action"]=op;body["schoolId"]=s.schoolId;body["role"]=s.role
        body["trip"]=trip.id;body["eventId"]=UUID().uuidString
        do {
            _=try await request("schoolTrips",body)
            if op=="position" { lastSuccess=Date(); return }
            notice="Saved"
            await fetch()
        } catch {
            notice="Update not confirmed. Refresh and check with your school."
            if op=="position" && ([7,16].contains((error as NSError).code) || Date().timeIntervalSince(lastSuccess)>180) {stop()}
        }
    }
    func share(_ trip:Trip) {
        guard ["driver","attendant"].contains(selected?.role ?? "") else {return}
        gps.delegate=self
        gps.desiredAccuracy=kCLLocationAccuracyBest
        gps.requestWhenInUseAuthorization()
        gps.showsBackgroundLocationIndicator=true
        gps.allowsBackgroundLocationUpdates=true
        lastSuccess=Date()
        sharing=trip.id
        gps.startUpdatingLocation()
    }
    func stop(){gps.stopUpdatingLocation();sharing=nil}
    nonisolated func locationManager(_ manager:CLLocationManager,didUpdateLocations locations:[CLLocation]){
        guard let fix=locations.last, fix.horizontalAccuracy>=0,fix.horizontalAccuracy<=100,abs(fix.timestamp.timeIntervalSinceNow)<30 else{return}
        Task { @MainActor in
            guard !sending,let trip=trips.first(where:{$0.id==sharing}),Date().timeIntervalSince(lastSent)>=10 else{return}
            sending=true;lastSent=Date()
            defer {sending=false}
            await post(trip,"position",["lat":fix.coordinate.latitude,"lng":fix.coordinate.longitude,
                "accuracy":fix.horizontalAccuracy,"speed":fix.speed,"at":Int(fix.timestamp.timeIntervalSince1970*1000),"bus":trip.bus])
        }
    }
    nonisolated func locationManager(_ manager:CLLocationManager,didFailWithError error:Error){
        Task { @MainActor in notice="Location unavailable. Check permissions and signal." }
    }
}

@main
struct SafiriApp:App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) var delegate
    @StateObject var session=Session()
    @State var phone=""
    @State var code=""
    var body:some Scene {
        WindowGroup {
            NavigationStack {
                List {
                    if !session.notice.isEmpty { Text(session.notice).foregroundStyle(.secondary) }
                    if session.loggedIn {
                        Toggle("Kiswahili",isOn:$session.sw)
                        if let school=session.selected {
                            Button(school.school+" • "+school.role){session.choose(nil)}
                            if session.trips.isEmpty { Text("No active trips") }
                            if school.role=="parent" {
                                Absences(session:session).id("absence-"+school.id)
                                FamilyFees(session:session).id("fees-"+school.id)
                            }
                            ForEach(session.trips) { trip in Journey(session:session,trip:trip) }
                        } else {
                            ForEach(session.roles) { school in
                                Button(school.school+" • "+school.role){session.choose(school)}
                            }
                            Button("Refresh assignments"){Task{await session.match()}}
                        }
                        Button("Sign out",role:.destructive){session.signOut();code=""}
                    } else if session.connected {
                        TextField("School mobile number",text:$phone).keyboardType(.phonePad)
                        if session.verification.isEmpty {
                            Button("Send SMS code"){Task{await session.sendCode(phone)}}
                        } else {
                            TextField("Verification code",text:$code).textContentType(.oneTimeCode).keyboardType(.numberPad)
                            Button("Sign in"){Task{await session.signIn(code);code=""}}
                            Button("Use another number"){session.verification="";code=""}
                        }
                    }
                }
                .navigationTitle("Safiri")
                .buttonStyle(.borderless)
                .task {await session.start()}
                .task(id:session.selected?.id){
                    while session.selected != nil && !Task.isCancelled {
                        await session.fetch()
                        try? await Task.sleep(nanoseconds:15_000_000_000)
                    }
                }
            }
        }
    }
}
