import SwiftUI

struct Schedule: Decodable {
    struct Child: Decodable, Identifiable {let id,name:String}
    struct Absence: Decodable {
        let name,from,until,period:String
        let weekly,acknowledged:Bool
    }
    let students:[Child]
    let absences:[Absence]
}

struct Absences: View {
    @ObservedObject var session: Session
    @State private var schedule:Schedule?
    @State private var expanded=false
    @State private var start=Date()
    @State private var end=Date()
    @State private var period="both"
    @State private var weekly=false
    @State private var busy=false
    private let zone=TimeZone(identifier:"Africa/Nairobi")!
    private func day(_ date: Date)->String {
        let format=DateFormatter()
        format.locale=Locale(identifier:"en_US_POSIX")
        format.timeZone=zone
        format.dateFormat="yyyy-MM-dd"
        return format.string(from:date)
    }
    var body: some View {
        DisclosureGroup(session.sw ? "Kutokuwepo":"Absences",isExpanded:$expanded){
            if let schedule {
                ForEach(schedule.absences.indices,id:\.self){ i in
                    let row=schedule.absences[i]
                    Text(row.name+" • "+row.from+" to "+row.until)
                    Text(row.period+(row.weekly ? " weekly":"")+(row.acknowledged ? " • School confirmed":" • Sent"))
                }
                DatePicker("From",selection:$start,displayedComponents:.date)
                DatePicker("Until",selection:$end,in:start...,displayedComponents:.date)
                Picker("Trip",selection:$period){
                    ForEach(["both","morning","afternoon"],id:\.self){Text($0)}
                }
                Toggle("Repeat on this weekday",isOn:$weekly)
                ForEach(schedule.students){ child in
                    Button("Report absence for "+child.name){
                        busy=true
                        let info:[String:Any]=["action":"absence","student":child.id,"from":day(start),
                            "until":day(max(start,end)),"period":period,"weekly":weekly,"eventId":UUID().uuidString]
                        Task {
                            self.schedule=await session.schedule(info)
                            busy=false
                        }
                    }.disabled(busy)
                }
            }
            Button("Refresh notices"){Task{schedule=await session.schedule()}}
        }
        .environment(\.timeZone,zone)
        .task(id:expanded){if expanded {schedule=await session.schedule()}}
    }
}
