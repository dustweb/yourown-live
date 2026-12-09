# Only for the Android instrumentation APK. Error Prone's
# IncompatibleModifiers annotation describes Java compiler modifiers;
# javax.lang.model is not an Android runtime dependency.
# Do not suppress any other missing class or change app R8 rules.
-dontwarn javax.lang.model.element.Modifier
