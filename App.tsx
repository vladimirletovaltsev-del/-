import React, { useState, useEffect } from 'react';
import {
    SafeAreaView,
    StyleSheet,
    Text,
    View,
    TextInput,
    Button,
    NativeModules,
    NativeEventEmitter,
    PermissionsAndroid,
    Platform,
    Alert,
    Switch,
    ScrollView,
    ActivityIndicator,
    Dimensions,
} from 'react-native';

const { PolarModule } = NativeModules;
const polarEmitter = new NativeEventEmitter(PolarModule);
const { width } = Dimensions.get('window');

const App = () => {
    // Оставил пустым, введите ID (D0769124) прямо на экране телефона
    const [deviceId, setDeviceId] = useState('');
    const [isMockMode, setIsMockMode] = useState(true);
    const [isConnected, setIsConnected] = useState(false);
    const [isLoading, setIsLoading] = useState(false);

    const [heartRate, setHeartRate] = useState<number | null>(null);
    const [heartRateHistory, setHeartRateHistory] = useState<number[]>([]);

    const [stepsToday, setStepsToday] = useState<number>(0);
    const [distanceToday, setDistanceToday] = useState<number>(0);

    const [weeklyStats, setWeeklyStats] = useState({
        monday: 0, tuesday: 0, wednesday: 0, thursday: 0,
        friday: 0, saturday: 0, sunday: 0, weekTotal: 0, dailyAverage: 0,
    });

    useEffect(() => {
        const initModule = async () => {
            try {
                setIsLoading(true);
                await PolarModule.initialize(isMockMode);
                console.log('Модуль инициализирован, isMockMode:', isMockMode);
            } catch (error) {
                console.error('Ошибка инициализации:', error);
            } finally {
                setIsLoading(false);
            }
        };

        initModule();
    }, [isMockMode]);

    useEffect(() => {
        const subscriptions = [
            polarEmitter.addListener('onHeartRateUpdate', (data) => {
                setHeartRate(data.hr);
                setHeartRateHistory(prev => [...prev.slice(-19), data.hr]);
            }),

            polarEmitter.addListener('onActivityUpdate', (data) => {
                setStepsToday(data.steps);
                setDistanceToday(data.distance);
            }),

            polarEmitter.addListener('onWeeklyDistanceUpdate', (data) => {
                setWeeklyStats({
                    monday: data.monday, tuesday: data.tuesday, wednesday: data.wednesday,
                    thursday: data.thursday, friday: data.friday, saturday: data.saturday,
                    sunday: data.sunday, weekTotal: data.weekTotal, dailyAverage: data.dailyAverage,
                });
            }),

            // ВАЖНО: Выключаем загрузку ТОЛЬКО когда часы РЕАЛЬНО подключились
            polarEmitter.addListener('onDeviceConnected', () => {
                setIsLoading(false);
                setIsConnected(true);
                Alert.alert('Успех', 'Устройство подключено');
            }),

            polarEmitter.addListener('onDeviceDisconnected', () => {
                setIsLoading(false);
                setIsConnected(false);
                setHeartRate(null);
                setHeartRateHistory([]);
                Alert.alert('Информация', 'Устройство отключено');
            }),
        ];

        return () => {
            subscriptions.forEach(sub => sub.remove());
        };
    }, []);

    const requestPermissions = async () => {
        if (Platform.OS === 'android') {
            if (Platform.Version >= 31) { // Android 12+
                const result = await PermissionsAndroid.requestMultiple([
                    PermissionsAndroid.PERMISSIONS.BLUETOOTH_SCAN,
                    PermissionsAndroid.PERMISSIONS.BLUETOOTH_CONNECT,
                ]);
                return result['android.permission.BLUETOOTH_SCAN'] === 'granted' &&
                       result['android.permission.BLUETOOTH_CONNECT'] === 'granted';
            } else { // Android 11 и ниже
                const granted = await PermissionsAndroid.request(
                    PermissionsAndroid.PERMISSIONS.ACCESS_FINE_LOCATION
                );
                return granted === 'granted';
            }
        }
        return true;
    };

    const handleConnect = async () => {
        if (!deviceId) {
            Alert.alert('Ошибка', 'Введите ID устройства');
            return;
        }

        if (!isMockMode) {
            const hasPermissions = await requestPermissions();
            if (!hasPermissions) {
                Alert.alert('Ошибка', 'Нет прав на использование Bluetooth / Геолокации');
                return;
            }
        }

        try {
            setIsLoading(true); // Включаем спиннер
            await PolarModule.connectToDevice(deviceId);
            // Если мы в MockMode, SDK отвечает мгновенно
            if (isMockMode) {
                setIsLoading(false);
            }
            // В реальном режиме код идет дальше, а лоадер крутится, пока не сработает 'onDeviceConnected'
        } catch (error: any) {
            setIsLoading(false);
            Alert.alert('Ошибка', error.message || 'Не удалось подключиться');
        }
    };

    const handleDisconnect = async () => {
        try {
            setIsLoading(true);
            await PolarModule.disconnect();
        } catch (error: any) {
            setIsLoading(false);
            Alert.alert('Ошибка', error.message);
        }
    };

    const getActivityData = async () => {
        try {
            const data = await PolarModule.getActivityData();
            console.log('Данные активности:', data);
        } catch (error) {
            console.error('Ошибка получения данных:', error);
        }
    };

    const resetDailyActivity = async () => {
        try {
            await PolarModule.resetDailyActivity();
            Alert.alert('Успех', 'Дневная активность сброшена');
        } catch (error: any) {
            Alert.alert('Ошибка', error.message);
        }
    };

    const renderWeeklyChart = () => {
        const days = [
            { label: 'Пн', value: weeklyStats.monday },
            { label: 'Вт', value: weeklyStats.tuesday },
            { label: 'Ср', value: weeklyStats.wednesday },
            { label: 'Чт', value: weeklyStats.thursday },
            { label: 'Пт', value: weeklyStats.friday },
            { label: 'Сб', value: weeklyStats.saturday },
            { label: 'Вс', value: weeklyStats.sunday },
        ];

        const maxValue = Math.max(...days.map(d => d.value), 1);

        return (
            <View style={styles.weeklyChart}>
                {days.map((day, index) => (
                    <View key={index} style={styles.chartBarContainer}>
                        <View style={styles.chartBarWrapper}>
                            <View style={[styles.chartBar, { height: (day.value / maxValue) * 80 }]} />
                        </View>
                        <Text style={styles.chartBarLabel}>{day.label}</Text>
                        <Text style={styles.chartBarValue}>{day.value.toFixed(1)}</Text>
                    </View>
                ))}
            </View>
        );
    };

    return (
        <SafeAreaView style={styles.container}>
            <ScrollView contentContainerStyle={styles.scrollContent}>
                <View style={styles.content}>
                    <Text style={styles.title}>Polar Fitness Tracker</Text>

                    <View style={styles.modeSection}>
                        <Text style={styles.sectionTitle}>Режим работы</Text>
                        <View style={styles.switchContainer}>
                            <Text>Режим эмулятора</Text>
                            <Switch
                                value={isMockMode}
                                onValueChange={setIsMockMode}
                                disabled={isConnected || isLoading}
                            />
                        </View>
                        <Text style={styles.modeDescription}>
                            {isMockMode ? 'Данные генерируются' : 'Реальное устройство'}
                        </Text>
                    </View>

                    <View style={styles.connectionSection}>
                        <Text style={styles.sectionTitle}>Подключение</Text>
                        <TextInput
                            style={styles.input}
                            placeholder="Введите ID (например: D0769124)"
                            value={deviceId}
                            onChangeText={setDeviceId}
                            editable={!isConnected && !isLoading}
                        />
                        <Button
                            title={isConnected ? "Отключиться" : "Подключиться"}
                            onPress={isConnected ? handleDisconnect : handleConnect}
                            color={isConnected ? "#FF3B30" : "#007AFF"}
                            disabled={isLoading}
                        />
                    </View>

                    {isLoading && (
                        <View style={styles.loadingContainer}>
                            <ActivityIndicator size="large" color="#007AFF" />
                            <Text style={{marginTop: 10, color: '#8E8E93'}}>Поиск часов. Включите GPS...</Text>
                        </View>
                    )}

                    {isConnected && (
                        <>
                            <View style={styles.heartRateSection}>
                                <Text style={styles.sectionTitle}>Пульс</Text>
                                <View style={styles.heartRateContainer}>
                                    <Text style={styles.heartRateValue}>{heartRate || '--'}</Text>
                                    <Text style={styles.heartRateUnit}>уд/мин</Text>
                                </View>
                            </View>

                            <View style={styles.activitySection}>
                                <Text style={styles.sectionTitle}>Активность сегодня</Text>
                                <View style={styles.statsRow}>
                                    <View style={styles.statBox}>
                                        <Text style={styles.statValue}>{stepsToday}</Text>
                                        <Text style={styles.statLabel}>шагов</Text>
                                    </View>
                                    <View style={styles.statBox}>
                                        <Text style={styles.statValue}>{distanceToday.toFixed(2)}</Text>
                                        <Text style={styles.statLabel}>км</Text>
                                    </View>
                                </View>
                            </View>

                            <View style={styles.weeklySection}>
                                <Text style={styles.sectionTitle}>
                                    Дистанция: {weeklyStats.weekTotal.toFixed(2)} км
                                </Text>
                                {renderWeeklyChart()}
                            </View>

                            <View style={styles.controlsSection}>
                                <Button title="Получить данные" onPress={getActivityData} color="#34C759" />
                                {isMockMode && (
                                    <View style={{ marginTop: 10 }}>
                                        <Button title="Сбросить активность" onPress={resetDailyActivity} color="#FF9500" />
                                    </View>
                                )}
                            </View>
                        </>
                    )}
                </View>
            </ScrollView>
        </SafeAreaView>
    );
};

const styles = StyleSheet.create({
    container: { flex: 1, backgroundColor: '#F2F2F7' },
    scrollContent: { flexGrow: 1 },
    content: { padding: 20 },
    title: { fontSize: 28, fontWeight: 'bold', textAlign: 'center', marginBottom: 30, color: '#1C1C1E' },
    modeSection: { backgroundColor: 'white', borderRadius: 12, padding: 16, marginBottom: 16, elevation: 3 },
    sectionTitle: { fontSize: 18, fontWeight: '600', marginBottom: 12, color: '#1C1C1E' },
    switchContainer: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', marginBottom: 8 },
    modeDescription: { fontSize: 14, color: '#8E8E93', fontStyle: 'italic' },
    connectionSection: { backgroundColor: 'white', borderRadius: 12, padding: 16, marginBottom: 16, elevation: 3 },
    input: { height: 44, borderWidth: 1, borderColor: '#C7C7CC', borderRadius: 8, paddingHorizontal: 12, marginBottom: 16, fontSize: 16 },
    loadingContainer: { alignItems: 'center', padding: 20 },
    heartRateSection: { backgroundColor: 'white', borderRadius: 12, padding: 16, marginBottom: 16, elevation: 3 },
    heartRateContainer: { alignItems: 'center', paddingVertical: 20 },
    heartRateValue: { fontSize: 72, fontWeight: 'bold', color: '#FF3B30' },
    heartRateUnit: { fontSize: 16, color: '#8E8E93', marginTop: 4 },
    activitySection: { backgroundColor: 'white', borderRadius: 12, padding: 16, marginBottom: 16, elevation: 3 },
    statsRow: { flexDirection: 'row', justifyContent: 'space-around' },
    statBox: { alignItems: 'center', padding: 20, flex: 1 },
    statValue: { fontSize: 32, fontWeight: 'bold', color: '#007AFF' },
    statLabel: { fontSize: 14, color: '#8E8E93', marginTop: 4 },
    weeklySection: { backgroundColor: 'white', borderRadius: 12, padding: 16, marginBottom: 16, elevation: 3 },
    weeklyChart: { flexDirection: 'row', justifyContent: 'space-between', height: 120 },
    chartBarContainer: { alignItems: 'center', flex: 1 },
    chartBarWrapper: { flex: 1, justifyContent: 'flex-end', width: 30 },
    chartBar: { backgroundColor: '#34C759', borderRadius: 4, width: 20, alignSelf: 'center' },
    chartBarLabel: { marginTop: 8, fontSize: 12, color: '#8E8E93' },
    chartBarValue: { fontSize: 10, color: '#C7C7CC', marginTop: 2 },
    controlsSection: { backgroundColor: 'white', borderRadius: 12, padding: 16, elevation: 3 },
});

export default App;