/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */

import Foundation

/// Region codes of large cloud providers found in host / reverse DNS names
/// (CloudRegions object of GeoIp.kt).  Generated from the Kotlin table.
enum CloudRegions {
    private static let REGIONS: [(String, String)] = [
        ("eu-north-1", "Stockholm"),
        ("eu-west-1", "Dublin"),
        ("eu-west-2", "London"),
        ("eu-west-3", "Paris"),
        ("eu-central-1", "Frankfurt"),
        ("eu-central-2", "Zurich"),
        ("eu-south-1", "Milan"),
        ("eu-south-2", "Madrid"),
        ("me-south-1", "Bahrain"),
        ("me-central-1", "Dubai"),
        ("il-central-1", "Tel Aviv"),
        ("us-east-1", "Ashburn"),
        ("us-east-2", "Columbus"),
        ("us-west-1", "San Francisco"),
        ("us-west-2", "Portland"),
        ("ca-central-1", "Montreal"),
        ("sa-east-1", "Sao Paulo"),
        ("af-south-1", "Cape Town"),
        ("ap-south-1", "Mumbai"),
        ("ap-southeast-1", "Singapore"),
        ("ap-southeast-2", "Sydney"),
        ("ap-southeast-3", "Jakarta"),
        ("ap-northeast-1", "Tokyo"),
        ("ap-northeast-2", "Seoul"),
        ("ap-northeast-3", "Osaka"),
        ("ap-east-1", "Hong Kong"),
        ("europe-north1", "Helsinki"),
        ("europe-west1", "Brussels"),
        ("europe-west2", "London"),
        ("europe-west3", "Frankfurt"),
        ("europe-west4", "Amsterdam"),
        ("europe-west6", "Zurich"),
        ("swedencentral", "Stockholm"),
        ("northeurope", "Dublin"),
        ("westeurope", "Amsterdam"),
        ("uaenorth", "Dubai"),
        ("germanywestcentral", "Frankfurt"),
        ("uksouth", "London"),
        ("fra1", "Frankfurt"),
        ("ams3", "Amsterdam"),
        ("lon1", "London"),
        ("sgp1", "Singapore"),
        ("nyc1", "New York"),
        ("nyc3", "New York"),
        ("sfo3", "San Francisco"),
        ("tor1", "Toronto"),
        ("blr1", "Bangalore"),
    ]

    static func find(_ name: String) -> ServerLocation? {
        let n = name.lowercased()
        for (code, city) in REGIONS {
            guard let r = n.range(of: code) else { continue }
            let before: Character = r.lowerBound == n.startIndex ? "." : n[n.index(before: r.lowerBound)]
            let after: Character = r.upperBound == n.endIndex ? "." : n[r.upperBound]
            let okB = !(before.isLetter || before.isNumber)
            let okA = !(after.isLetter || after.isNumber)
            if okB && okA { return Cities.find(city: city) }
        }
        return nil
    }
}

/// Country level fallback: capital city per country code top level domain
/// (Countries object of GeoIp.kt).  Generated from the Kotlin table.
enum Countries {
    static let BY_CODE: [String: ServerLocation] = [
        "se": ServerLocation(city: "Sweden", country: "Sweden", lat: 59.33, lon: 18.07, countryOnly: true),
        "no": ServerLocation(city: "Norway", country: "Norway", lat: 59.91, lon: 10.75, countryOnly: true),
        "dk": ServerLocation(city: "Denmark", country: "Denmark", lat: 55.68, lon: 12.57, countryOnly: true),
        "fi": ServerLocation(city: "Finland", country: "Finland", lat: 60.17, lon: 24.94, countryOnly: true),
        "is": ServerLocation(city: "Iceland", country: "Iceland", lat: 64.15, lon: -21.94, countryOnly: true),
        "uk": ServerLocation(city: "United Kingdom", country: "United Kingdom", lat: 51.51, lon: -0.13, countryOnly: true),
        "gb": ServerLocation(city: "United Kingdom", country: "United Kingdom", lat: 51.51, lon: -0.13, countryOnly: true),
        "ie": ServerLocation(city: "Ireland", country: "Ireland", lat: 53.35, lon: -6.26, countryOnly: true),
        "fr": ServerLocation(city: "France", country: "France", lat: 48.86, lon: 2.35, countryOnly: true),
        "nl": ServerLocation(city: "Netherlands", country: "Netherlands", lat: 52.37, lon: 4.90, countryOnly: true),
        "be": ServerLocation(city: "Belgium", country: "Belgium", lat: 50.85, lon: 4.35, countryOnly: true),
        "lu": ServerLocation(city: "Luxembourg", country: "Luxembourg", lat: 49.61, lon: 6.13, countryOnly: true),
        "de": ServerLocation(city: "Germany", country: "Germany", lat: 50.11, lon: 8.68, countryOnly: true),
        "ch": ServerLocation(city: "Switzerland", country: "Switzerland", lat: 47.38, lon: 8.54, countryOnly: true),
        "at": ServerLocation(city: "Austria", country: "Austria", lat: 48.21, lon: 16.37, countryOnly: true),
        "cz": ServerLocation(city: "Czechia", country: "Czechia", lat: 50.08, lon: 14.44, countryOnly: true),
        "pl": ServerLocation(city: "Poland", country: "Poland", lat: 52.23, lon: 21.01, countryOnly: true),
        "hu": ServerLocation(city: "Hungary", country: "Hungary", lat: 47.50, lon: 19.04, countryOnly: true),
        "ro": ServerLocation(city: "Romania", country: "Romania", lat: 44.43, lon: 26.10, countryOnly: true),
        "bg": ServerLocation(city: "Bulgaria", country: "Bulgaria", lat: 42.70, lon: 23.32, countryOnly: true),
        "rs": ServerLocation(city: "Serbia", country: "Serbia", lat: 44.79, lon: 20.45, countryOnly: true),
        "gr": ServerLocation(city: "Greece", country: "Greece", lat: 37.98, lon: 23.73, countryOnly: true),
        "it": ServerLocation(city: "Italy", country: "Italy", lat: 41.90, lon: 12.50, countryOnly: true),
        "es": ServerLocation(city: "Spain", country: "Spain", lat: 40.42, lon: -3.70, countryOnly: true),
        "pt": ServerLocation(city: "Portugal", country: "Portugal", lat: 38.72, lon: -9.14, countryOnly: true),
        "ua": ServerLocation(city: "Ukraine", country: "Ukraine", lat: 50.45, lon: 30.52, countryOnly: true),
        "lv": ServerLocation(city: "Latvia", country: "Latvia", lat: 56.95, lon: 24.11, countryOnly: true),
        "ee": ServerLocation(city: "Estonia", country: "Estonia", lat: 59.44, lon: 24.75, countryOnly: true),
        "lt": ServerLocation(city: "Lithuania", country: "Lithuania", lat: 54.69, lon: 25.28, countryOnly: true),
        "ru": ServerLocation(city: "Russia", country: "Russia", lat: 55.76, lon: 37.62, countryOnly: true),
        "tr": ServerLocation(city: "Turkey", country: "Turkey", lat: 41.01, lon: 28.98, countryOnly: true),
        "am": ServerLocation(city: "Armenia", country: "Armenia", lat: 40.18, lon: 44.51, countryOnly: true),
        "ge": ServerLocation(city: "Georgia", country: "Georgia", lat: 41.72, lon: 44.79, countryOnly: true),
        "az": ServerLocation(city: "Azerbaijan", country: "Azerbaijan", lat: 40.41, lon: 49.87, countryOnly: true),
        "ae": ServerLocation(city: "United Arab Emirates", country: "United Arab Emirates", lat: 25.20, lon: 55.27, countryOnly: true),
        "qa": ServerLocation(city: "Qatar", country: "Qatar", lat: 25.29, lon: 51.53, countryOnly: true),
        "bh": ServerLocation(city: "Bahrain", country: "Bahrain", lat: 26.23, lon: 50.59, countryOnly: true),
        "sa": ServerLocation(city: "Saudi Arabia", country: "Saudi Arabia", lat: 24.71, lon: 46.68, countryOnly: true),
        "om": ServerLocation(city: "Oman", country: "Oman", lat: 23.59, lon: 58.41, countryOnly: true),
        "il": ServerLocation(city: "Israel", country: "Israel", lat: 32.09, lon: 34.78, countryOnly: true),
        "eg": ServerLocation(city: "Egypt", country: "Egypt", lat: 30.04, lon: 31.24, countryOnly: true),
        "pk": ServerLocation(city: "Pakistan", country: "Pakistan", lat: 24.86, lon: 67.01, countryOnly: true),
        "in": ServerLocation(city: "India", country: "India", lat: 19.08, lon: 72.88, countryOnly: true),
        "sg": ServerLocation(city: "Singapore", country: "Singapore", lat: 1.35, lon: 103.82, countryOnly: true),
        "my": ServerLocation(city: "Malaysia", country: "Malaysia", lat: 3.14, lon: 101.69, countryOnly: true),
        "id": ServerLocation(city: "Indonesia", country: "Indonesia", lat: -6.21, lon: 106.85, countryOnly: true),
        "th": ServerLocation(city: "Thailand", country: "Thailand", lat: 13.76, lon: 100.50, countryOnly: true),
        "vn": ServerLocation(city: "Vietnam", country: "Vietnam", lat: 21.03, lon: 105.85, countryOnly: true),
        "ph": ServerLocation(city: "Philippines", country: "Philippines", lat: 14.60, lon: 120.98, countryOnly: true),
        "hk": ServerLocation(city: "Hong Kong", country: "Hong Kong", lat: 22.32, lon: 114.17, countryOnly: true),
        "tw": ServerLocation(city: "Taiwan", country: "Taiwan", lat: 25.03, lon: 121.57, countryOnly: true),
        "kr": ServerLocation(city: "South Korea", country: "South Korea", lat: 37.57, lon: 126.98, countryOnly: true),
        "jp": ServerLocation(city: "Japan", country: "Japan", lat: 35.68, lon: 139.69, countryOnly: true),
        "au": ServerLocation(city: "Australia", country: "Australia", lat: -33.87, lon: 151.21, countryOnly: true),
        "nz": ServerLocation(city: "New Zealand", country: "New Zealand", lat: -36.85, lon: 174.76, countryOnly: true),
        "za": ServerLocation(city: "South Africa", country: "South Africa", lat: -26.20, lon: 28.05, countryOnly: true),
        "ca": ServerLocation(city: "Canada", country: "Canada", lat: 43.65, lon: -79.38, countryOnly: true),
        "us": ServerLocation(city: "United States", country: "United States", lat: 39.04, lon: -77.49, countryOnly: true),
        "mx": ServerLocation(city: "Mexico", country: "Mexico", lat: 19.43, lon: -99.13, countryOnly: true),
        "br": ServerLocation(city: "Brazil", country: "Brazil", lat: -23.55, lon: -46.63, countryOnly: true),
        "ar": ServerLocation(city: "Argentina", country: "Argentina", lat: -34.60, lon: -58.38, countryOnly: true),
        "cl": ServerLocation(city: "Chile", country: "Chile", lat: -33.45, lon: -70.67, countryOnly: true),
        "co": ServerLocation(city: "Colombia", country: "Colombia", lat: 4.71, lon: -74.07, countryOnly: true),
        "ir": ServerLocation(city: "Iran", country: "Iran", lat: 35.69, lon: 51.39, countryOnly: true),
    ]

    static func nameOf(code: String?) -> String? {
        guard let code = code else { return nil }
        return BY_CODE[code.lowercased()]?.country ?? code
    }

    /// country of a host name's country code TLD ("vpn.example.se" -> Sweden)
    static func fromHost(_ host: String) -> ServerLocation? {
        let h = host.trimmingCharacters(in: .whitespaces).trimmingCharacters(in: CharacterSet(charactersIn: ".")).lowercased()
        if h.isEmpty { return nil }
        if h.allSatisfy({ $0.isNumber || $0 == "." || $0 == ":" }) { return nil }
        guard let tld = h.split(separator: ".").last else { return nil }
        let t = String(tld)
        return t.count == 2 ? BY_CODE[t] : nil
    }
}
