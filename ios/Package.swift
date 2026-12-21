// swift-tools-version: 5.9
import PackageDescription
let package = Package(name:"ContactsCore",platforms:[.iOS(.v16)],products:[.library(name:"ContactsCore",targets:["ContactsCore"])],targets:[.target(name:"ContactsCore"),.testTarget(name:"ContactsCoreTests",dependencies:["ContactsCore"])])
