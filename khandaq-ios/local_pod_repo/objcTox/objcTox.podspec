#
# Be sure to run `pod lib lint objcTox.podspec' to ensure this is a
# valid spec and remove all comments before submitting the spec.
#
# Any lines starting with a # are optional, but encouraged
#
# To learn more about a Podspec see http://guides.cocoapods.org/syntax/podspec.html
#

Pod::Spec.new do |s|
  s.name             = "objcTox"
  s.version          = "0.9.18"
  s.summary          = "Objective-C wrapper for Tox"
  s.homepage         = "https://github.com/Zoxcore/objcTox"
  s.license          = "MIT"
  s.author           = { "Dmytro Vorobiov" => "d@dvor.me" }
  s.source           = {
      :git => "https://github.com/Zoxcore/objcTox.git",
      :tag => s.version.to_s,
      :submodules => false
  }

  s.ios.deployment_target = '8.0'
  s.osx.deployment_target = '10.9'
  s.requires_arc = true

  s.source_files = 'Classes/**/*.{m,h}'
  s.public_header_files = 'Classes/Public/**/*.h'
  s.dependency 'toxcore', '~> 0.2.19'
  s.dependency 'TPCircularBuffer', '~> 0.0.1'
  s.dependency 'CocoaLumberjack', '1.9.2'
  s.dependency 'Realm', '10.36.0'

  # KHANDAQ (inbox #137): the history for new members is served (a 02 60 answered) by Debug builds only, until it is
  # checked with two clients: the coordinator's rule for the history of Khandaq Community before a release ships it
  # (docs/DESIGN-history-new-members.md; docs/PARITY.md, GRP-18). Release and TestFlight builds leave the macro out
  # and answer no 02 60 (OCTNewMemberHistoryServer). Asking for the history and the founder's choice stay on.
  # A setting of its own keeps the definitions CocoaPods writes (COCOAPODS=1) in every configuration.
  s.pod_target_xcconfig = {
      'KQ_SERVE_NEW_MEMBER_HISTORY_DEFINITION[config=Debug]' => 'KQ_SERVE_NEW_MEMBER_HISTORY=1',
      'GCC_PREPROCESSOR_DEFINITIONS' => '$(KQ_SERVE_NEW_MEMBER_HISTORY_DEFINITION)'
  }

  s.resource_bundle = {
      'objcTox' => 'Classes/Public/Manager/nodes.json'
  }
end
