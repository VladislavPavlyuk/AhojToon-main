'use strict';

import React, { Component } from 'react';
import {
  ActivityIndicator,
  AsyncStorage,
  BackHandler,
  Dimensions,
  Image,
  NativeModules,
  ScrollView,
  StatusBar,
  StyleSheet,
  Text,
  TouchableOpacity,
  View
} from 'react-native';

var qnap = require('./qnap');
var QnapClient = qnap.QnapClient;
var displayName = qnap.displayName;
var dirname = qnap.dirname;
var basename = qnap.basename;

var RECENTS_KEY = 'ahojtoon.recents';
var FOLDER_COLORS = ['#FFD54A', '#FF8A65', '#81D4FA', '#A5D6A7', '#CE93D8', '#FFAB91'];
var VIDEO_COLORS = ['#FF6B8A', '#7E6BFF', '#26C6DA', '#66BB6A', '#FFA726', '#EC407A'];

function colorFor(name, palette) {
  var hash = 0;
  var i;
  for (i = 0; i < name.length; i++) {
    hash = (hash + name.charCodeAt(i) * (i + 3)) % 997;
  }
  return palette[hash % palette.length];
}

function columnsForWidth(width) {
  if (width >= 1100) {
    return 4;
  }
  if (width >= 800) {
    return 3;
  }
  return 2;
}

export default class App extends Component {
  constructor(props) {
    super(props);
    this.client = new QnapClient();
    this.state = {
      screen: 'boot',
      error: '',
      path: '',
      title: 'Мультики',
      stack: [],
      items: [],
      recents: [],
      loading: true,
      width: Dimensions.get('window').width,
      height: Dimensions.get('window').height
    };
    this.onBack = this.onBack.bind(this);
    this.onLayout = this.onLayout.bind(this);
  }

  componentDidMount() {
    BackHandler.addEventListener('hardwareBackPress', this.onBack);
    this.bootstrap();
  }

  componentWillUnmount() {
    BackHandler.removeEventListener('hardwareBackPress', this.onBack);
  }

  onLayout(e) {
    var layout = e.nativeEvent.layout;
    this.setState({ width: layout.width, height: layout.height });
  }

  onBack() {
    if (this.state.stack.length > 0) {
      this.goBack();
      return true;
    }
    return false;
  }

  bootstrap() {
    var self = this;
    self.setState({ screen: 'boot', loading: true, error: '' });
    AsyncStorage.getItem(RECENTS_KEY)
      .then(function (raw) {
        var recents = [];
        if (raw) {
          try {
            recents = JSON.parse(raw) || [];
          } catch (e) {
            recents = [];
          }
        }
        self.setState({ recents: recents });
        return self.client.login();
      })
      .then(function () {
        return self.openPath('', 'Мультики', true);
      })
      .catch(function (err) {
        var message = 'Коробочка с мультиками не отвечает.\nПроверьте, что планшет в домашней сети, и нажмите ещё раз.';
        if (err && err.message === 'login') {
          message = 'Не пускает к мультикам.\nПозовите взрослого проверить коробочку.';
        } else if (err && err.message === '2fa') {
          message = 'Коробочка просит дополнительный код.\nНужен взрослый.';
        }
        self.setState({ screen: 'error', error: message, loading: false });
      });
  }

  openPath(path, title, replaceStack) {
    var self = this;
    var stack = replaceStack ? [] : self.state.stack.concat([{
      path: self.state.path,
      title: self.state.title
    }]);
    self.setState({
      screen: 'browse',
      loading: true,
      error: '',
      path: path,
      title: title || 'Мультики',
      stack: stack
    });
    return self.client.listPath(path).then(function (items) {
      self.setState({ items: items, loading: false, screen: 'browse' });
    }).catch(function () {
      self.setState({
        loading: false,
        screen: 'error',
        error: 'Не получилось открыть папку.\nНажмите ещё раз.'
      });
    });
  }

  goBack() {
    var stack = this.state.stack.slice();
    var prev = stack.pop();
    if (!prev) {
      return;
    }
    this.setState({ stack: stack, path: prev.path, title: prev.title, loading: true });
    var self = this;
    this.client.listPath(prev.path).then(function (items) {
      self.setState({ items: items, loading: false, screen: 'browse' });
    }).catch(function () {
      self.bootstrap();
    });
  }

  goHome() {
    this.openPath('', 'Мультики', true);
  }

  rememberRecent(item) {
    var recents = [{
      name: item.name,
      path: item.path
    }].concat(this.state.recents.filter(function (row) {
      return row.path !== item.path;
    })).slice(0, 8);
    this.setState({ recents: recents });
    AsyncStorage.setItem(RECENTS_KEY, JSON.stringify(recents));
  }

  playItem(item) {
    var self = this;
    var folder = dirname(item.path);
    var file = basename(item.path);
    var url = this.client.downloadUrl(folder, file);
    if (!url) {
      this.bootstrap();
      return;
    }
    this.rememberRecent(item);
    var playlist = this.state.items.filter(function (row) {
      return !row.isFolder;
    }).map(function (row) {
      return {
        title: displayName(row.name),
        url: self.client.downloadUrl(dirname(row.path), basename(row.path))
      };
    });
    var payload = JSON.stringify({
      title: displayName(item.name),
      url: url,
      items: playlist
    });
    if (NativeModules.VideoPlayer && NativeModules.VideoPlayer.play) {
      NativeModules.VideoPlayer.play(payload);
    }
  }

  onPressItem(item) {
    if (item.isFolder) {
      this.openPath(item.path, item.name, false);
    } else {
      this.playItem(item);
    }
  }

  renderHeader() {
    var canBack = this.state.stack.length > 0;
    return (
      <View style={styles.header}>
        <TouchableOpacity
          style={[styles.roundBtn, canBack ? styles.backBtn : styles.hiddenBtn]}
          disabled={!canBack}
          onPress={canBack ? this.goBack.bind(this) : null}
        >
          <Text style={styles.roundBtnText}>{canBack ? '‹' : ''}</Text>
        </TouchableOpacity>
        <View style={styles.headerTitleWrap}>
          <Text style={styles.logo}>AhojToon</Text>
          <Text numberOfLines={1} style={styles.headerTitle}>{this.state.title}</Text>
        </View>
        <TouchableOpacity style={[styles.roundBtn, styles.homeBtn]} onPress={this.goHome.bind(this)}>
          <Text style={styles.roundBtnText}>⌂</Text>
        </TouchableOpacity>
      </View>
    );
  }

  renderRecents(tileWidth) {
    if (this.state.path || !this.state.recents.length) {
      return null;
    }
    var self = this;
    return (
      <View style={styles.recentsBlock}>
        <Text style={styles.sectionTitle}>Смотрели недавно</Text>
        <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={styles.recentsRow}>
          {this.state.recents.map(function (item) {
            return (
              <TouchableOpacity
                key={item.path}
                style={[styles.recentCard, { backgroundColor: colorFor(item.name, VIDEO_COLORS) }]}
                onPress={self.playItem.bind(self, item)}
              >
                <View style={styles.playMark}><View style={styles.playTriangle} /></View>
                <Text numberOfLines={2} style={styles.recentName}>{displayName(item.name)}</Text>
              </TouchableOpacity>
            );
          })}
        </ScrollView>
      </View>
    );
  }

  renderGrid() {
    var width = this.state.width || Dimensions.get('window').width;
    var cols = columnsForWidth(width);
    var gap = 16;
    var pad = 18;
    var tileWidth = Math.floor((width - pad * 2 - gap * (cols - 1)) / cols);
    var items = this.state.items;
    var rows = [];
    var i;
    for (i = 0; i < items.length; i += cols) {
      rows.push(items.slice(i, i + cols));
    }
    var self = this;
    return (
      <ScrollView contentContainerStyle={styles.grid} showsVerticalScrollIndicator={false}>
        {this.renderRecents(tileWidth)}
        {items.length === 0 && !this.state.loading ? (
          <View style={styles.emptyBox}>
            <Text style={styles.emptyTitle}>Тут пока пусто</Text>
            <Text style={styles.emptyText}>В этой папке нет мультиков.{'\n'}Нажмите стрелку, чтобы вернуться.</Text>
          </View>
        ) : null}
        {rows.map(function (row, rowIdx) {
          return (
            <View key={'r' + rowIdx} style={styles.gridRow}>
              {row.map(function (item) {
                return self.renderTile(item, tileWidth);
              })}
              {row.length < cols ? <View style={{ flex: cols - row.length }} /> : null}
            </View>
          );
        })}
      </ScrollView>
    );
  }

  renderTile(item, tileWidth) {
    var isFolder = item.isFolder;
    var color = colorFor(item.name, isFolder ? FOLDER_COLORS : VIDEO_COLORS);
    var folder = dirname(item.path);
    var thumb = !isFolder ? this.client.thumbUrl(folder, item.name) : null;
    return (
      <TouchableOpacity
        key={item.path}
        style={[styles.tile, { width: tileWidth, backgroundColor: color }]}
        onPress={this.onPressItem.bind(this, item)}
        activeOpacity={0.8}
      >
        <View style={styles.tileArt}>
          {thumb ? (
            <Image
              source={{ uri: thumb }}
              style={styles.thumb}
              resizeMode="cover"
            />
          ) : (
            <View style={styles.tileGlyphWrap}>
              {isFolder ? <View style={styles.folderTab} /> : null}
              {isFolder ? (
                <View style={styles.folderBody} />
              ) : (
                <View style={styles.playMark}><View style={styles.playTriangle} /></View>
              )}
            </View>
          )}
        </View>
        <Text numberOfLines={2} style={styles.tileName}>
          {isFolder ? item.name : displayName(item.name)}
        </Text>
        <Text style={styles.tileKind}>{isFolder ? 'ПАПКА' : 'МУЛЬТИК'}</Text>
      </TouchableOpacity>
    );
  }

  renderBoot() {
    return (
      <View style={styles.center}>
        <View style={styles.sun} />
        <Text style={styles.bootLogo}>AhojToon</Text>
        <Text style={styles.bootText}>Ищу мультики...</Text>
        <ActivityIndicator size="large" color="#FFFFFF" style={{ marginTop: 18 }} />
      </View>
    );
  }

  renderError() {
    return (
      <View style={styles.center}>
        <Text style={styles.errorTitle}>Ой</Text>
        <Text style={styles.errorText}>{this.state.error}</Text>
        <TouchableOpacity style={styles.retryBtn} onPress={this.bootstrap.bind(this)}>
          <Text style={styles.retryText}>Ещё раз</Text>
        </TouchableOpacity>
      </View>
    );
  }

  render() {
    return (
      <View style={styles.root} onLayout={this.onLayout}>
        <StatusBar backgroundColor="#FF8B3D" barStyle="light-content" />
        {this.state.screen === 'boot' ? this.renderBoot() : null}
        {this.state.screen === 'error' ? this.renderError() : null}
        {this.state.screen === 'browse' ? (
          <View style={styles.flex}>
            {this.renderHeader()}
            <View style={styles.flex}>
              {this.renderGrid()}
              {this.state.loading ? (
                <View style={styles.loadingOverlay}>
                  <ActivityIndicator size="large" color="#FFFFFF" />
                </View>
              ) : null}
            </View>
          </View>
        ) : null}
      </View>
    );
  }
}

var styles = StyleSheet.create({
  root: {
    flex: 1,
    backgroundColor: '#5EC8F0'
  },
  flex: {
    flex: 1
  },
  header: {
    backgroundColor: '#FF8B3D',
    paddingTop: 18,
    paddingBottom: 12,
    paddingHorizontal: 14,
    flexDirection: 'row',
    alignItems: 'center'
  },
  headerTitleWrap: {
    flex: 1,
    alignItems: 'center'
  },
  logo: {
    color: '#FFFFFF',
    fontSize: 16,
    fontWeight: '700',
    opacity: 0.9
  },
  headerTitle: {
    color: '#FFFFFF',
    fontSize: 26,
    fontWeight: '700'
  },
  roundBtn: {
    width: 64,
    height: 64,
    borderRadius: 32,
    alignItems: 'center',
    justifyContent: 'center'
  },
  backBtn: {
    backgroundColor: '#FF5A5A'
  },
  homeBtn: {
    backgroundColor: '#7ED957'
  },
  hiddenBtn: {
    backgroundColor: 'transparent'
  },
  roundBtnText: {
    color: '#FFFFFF',
    fontSize: 36,
    fontWeight: '700',
    marginTop: -4
  },
  grid: {
    paddingHorizontal: 18,
    paddingTop: 10,
    paddingBottom: 40
  },
  gridRow: {
    flexDirection: 'row',
    justifyContent: 'flex-start',
    marginBottom: 16
  },
  tile: {
    borderRadius: 28,
    padding: 12,
    marginRight: 16,
    minHeight: 210
  },
  tileArt: {
    height: 110,
    borderRadius: 20,
    backgroundColor: 'rgba(255,255,255,0.35)',
    alignItems: 'center',
    justifyContent: 'center',
    overflow: 'hidden'
  },
  thumb: {
    position: 'absolute',
    left: 0,
    right: 0,
    top: 0,
    bottom: 0
  },
  tileGlyphWrap: {
    alignItems: 'center',
    justifyContent: 'center'
  },
  folderTab: {
    width: 36,
    height: 14,
    borderTopLeftRadius: 8,
    borderTopRightRadius: 8,
    backgroundColor: 'rgba(255,255,255,0.9)',
    alignSelf: 'flex-start',
    marginLeft: 18,
    marginBottom: -2
  },
  folderBody: {
    width: 88,
    height: 58,
    borderRadius: 12,
    backgroundColor: 'rgba(255,255,255,0.95)'
  },
  playMark: {
    width: 70,
    height: 70,
    borderRadius: 35,
    backgroundColor: 'rgba(255,255,255,0.95)',
    alignItems: 'center',
    justifyContent: 'center'
  },
  playTriangle: {
    width: 0,
    height: 0,
    borderTopWidth: 14,
    borderBottomWidth: 14,
    borderLeftWidth: 22,
    borderTopColor: 'transparent',
    borderBottomColor: 'transparent',
    borderLeftColor: '#333333',
    marginLeft: 6
  },
  tileName: {
    marginTop: 12,
    color: '#2B1B0E',
    fontSize: 20,
    fontWeight: '700'
  },
  tileKind: {
    marginTop: 4,
    color: 'rgba(43,27,14,0.7)',
    fontSize: 13,
    fontWeight: '700'
  },
  recentsBlock: {
    marginBottom: 8
  },
  sectionTitle: {
    color: '#FFFFFF',
    fontSize: 22,
    fontWeight: '700',
    marginBottom: 10,
    textShadowColor: 'rgba(0,0,0,0.15)',
    textShadowOffset: { width: 0, height: 1 },
    textShadowRadius: 2
  },
  recentsRow: {
    paddingBottom: 12
  },
  recentCard: {
    width: 180,
    height: 120,
    borderRadius: 22,
    marginRight: 12,
    padding: 12,
    justifyContent: 'space-between'
  },
  recentName: {
    color: '#FFFFFF',
    fontSize: 16,
    fontWeight: '700'
  },
  center: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    padding: 28,
    backgroundColor: '#5EC8F0'
  },
  sun: {
    width: 120,
    height: 120,
    borderRadius: 60,
    backgroundColor: '#FFD54A',
    marginBottom: 18,
    borderWidth: 8,
    borderColor: '#FFE082'
  },
  bootLogo: {
    fontSize: 44,
    fontWeight: '700',
    color: '#FFFFFF'
  },
  bootText: {
    marginTop: 8,
    fontSize: 22,
    color: '#FFFFFF'
  },
  errorTitle: {
    fontSize: 48,
    fontWeight: '700',
    color: '#FFFFFF',
    marginBottom: 12
  },
  errorText: {
    fontSize: 22,
    color: '#FFFFFF',
    textAlign: 'center',
    lineHeight: 30,
    marginBottom: 28
  },
  retryBtn: {
    backgroundColor: '#FF8B3D',
    paddingHorizontal: 36,
    paddingVertical: 18,
    borderRadius: 32
  },
  retryText: {
    color: '#FFFFFF',
    fontSize: 26,
    fontWeight: '700'
  },
  emptyBox: {
    backgroundColor: 'rgba(255,255,255,0.9)',
    borderRadius: 28,
    padding: 28,
    marginTop: 20
  },
  emptyTitle: {
    fontSize: 28,
    fontWeight: '700',
    color: '#2B1B0E',
    marginBottom: 8
  },
  emptyText: {
    fontSize: 20,
    color: '#2B1B0E',
    lineHeight: 28
  },
  loadingOverlay: {
    position: 'absolute',
    left: 0,
    right: 0,
    top: 0,
    bottom: 0,
    backgroundColor: 'rgba(0,0,0,0.18)',
    alignItems: 'center',
    justifyContent: 'center'
  }
});
