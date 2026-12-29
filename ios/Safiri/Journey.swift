import SwiftUI
import MapKit

struct Journey:View {
    @ObservedObject var session:Session
    let trip:Trip
    @State private var levels=""
    @State private var confirm:Rider?
    var body:some View {
        Section("Bus "+trip.plate) {
            if let live=trip.tracking {
                TimelineView(.periodic(from:.now,by:5)){ tick in
                    let fresh=live.fresh && tick.date.timeIntervalSince1970-(live.fix?.at ?? 0)/1000<=45
                    VStack(alignment:.leading){
                        Map {
                            ForEach(live.stops){ stop in
                                Marker(stop.name,coordinate:.init(latitude:stop.lat,longitude:stop.lng))
                            }
                            if let fix=live.fix {
                                Marker(fresh ? "Bus":"Last fix",systemImage:"bus.fill",coordinate:fix.point).tint(.teal)
                            }
                        }.frame(height:220).clipShape(RoundedRectangle(cornerRadius:14))
                        if let fix=live.fix {
                            Text(fix.source+" • "+Date(timeIntervalSince1970:fix.at/1000).formatted())
                        }
                        if !fresh { Text(session.sw ? "GPS haipatikani":"No fresh GPS. Estimates paused.") }
                        ForEach(live.stops){ stop in
                            if fresh,let value=stop.minutes {
                                Text(stop.name+" • "+(value==0 ? (session.sw ? "Limefika":"Arrived"):"~\(value) min"))
                            }
                        }
                    }
                }
                if session.selected?.role=="parent" {
                    TextField("Alert minutes, 0 for arrival",text:$levels)
                        .onAppear{levels=live.thresholds.map{String($0)}.joined(separator:",")}
                    Button("Save trip alerts"){
                        let parts=levels.split(separator:",")
                        let values=parts.compactMap{Int($0.trimmingCharacters(in:.whitespaces))}
                        guard values.count==parts.count,values.count<=5,values.allSatisfy({(0...60).contains($0)}) else {
                            session.notice="Use up to five times between 0 and 60.";return
                        }
                        Task{await session.post(trip,"preferences",["levels":values])}
                    }
                }else if ["driver","attendant"].contains(session.selected?.role ?? "") {
                    if session.sharing==trip.id { Button("Stop GPS sharing"){session.stop()} }
                    else { Button("Share location during this trip"){session.share(trip)} }
                }
                if live.canMessage && session.selected?.role != "driver" {
                    ForEach(live.messages.indices,id:\.self){ i in
                        let line=live.messages[i]
                        Text(line.role+" • "+(session.sw ? line.sw:line.en))
                    }
                }
            }
            ForEach(trip.students){ rider in
                Text(rider.name+" • "+rider.state)
                if session.selected?.role=="parent" {
                    if ["missing","found"].contains(rider.check) {
                        Button("Confirm safety"){confirm=rider}
                    }
                    if ["expected","aboard"].contains(rider.state) {
                        Button(session.sw ? "Tumefika kituoni":"We are at the stop"){
                            Task{await session.post(trip,"message",["student":rider.id,"phrase":"ready"])}
                        }
                    }
                }
            }
            ForEach(trip.alerts){ alert in
                Text(alert.type.replacingOccurrences(of:"_",with:" "))
                if !alert.acknowledged {
                    Button("Acknowledge"){Task{await session.post(trip,"ack",["alert":alert.id])}}
                }
            }
            if let url=URL(string:"tel:+"+trip.coordinator){Link("Call coordinator",destination:url)}
        }
        .confirmationDialog("Confirm this child is safe?",isPresented:Binding(get:{confirm != nil},set:{if !$0{confirm=nil}}),presenting:confirm){ rider in
            Button("I confirm "+rider.name+" is safe"){
                Task{await session.post(trip,"safe",["student":rider.id,"version":rider.version])}
            }
        }
    }
}
