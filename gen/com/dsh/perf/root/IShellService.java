/*
 * This file is auto-generated.  DO NOT MODIFY.
 */
package com.dsh.perf.root;
public interface IShellService extends android.os.IInterface
{
  /** Default implementation for IShellService. */
  public static class Default implements com.dsh.perf.root.IShellService
  {
    @Override public void destroy() throws android.os.RemoteException
    {
    }
    @Override public java.lang.String readCpuStat() throws android.os.RemoteException
    {
      return null;
    }
    @Override public java.lang.String readGpuBusy() throws android.os.RemoteException
    {
      return null;
    }
    @Override public java.lang.String readGpuModel() throws android.os.RemoteException
    {
      return null;
    }
    @Override public java.lang.String readThermal() throws android.os.RemoteException
    {
      return null;
    }
    @Override public java.lang.String probeRoot() throws android.os.RemoteException
    {
      return null;
    }
    @Override public java.lang.String runRootScript(java.lang.String script, int timeoutMs) throws android.os.RemoteException
    {
      return null;
    }
    @Override public java.lang.String runShellScript(java.lang.String script, int timeoutMs) throws android.os.RemoteException
    {
      return null;
    }
    @Override
    public android.os.IBinder asBinder() {
      return null;
    }
  }
  /** Local-side IPC implementation stub class. */
  public static abstract class Stub extends android.os.Binder implements com.dsh.perf.root.IShellService
  {
    private static final java.lang.String DESCRIPTOR = "com.dsh.perf.root.IShellService";
    /** Construct the stub at attach it to the interface. */
    public Stub()
    {
      this.attachInterface(this, DESCRIPTOR);
    }
    /**
     * Cast an IBinder object into an com.dsh.perf.root.IShellService interface,
     * generating a proxy if needed.
     */
    public static com.dsh.perf.root.IShellService asInterface(android.os.IBinder obj)
    {
      if ((obj==null)) {
        return null;
      }
      android.os.IInterface iin = obj.queryLocalInterface(DESCRIPTOR);
      if (((iin!=null)&&(iin instanceof com.dsh.perf.root.IShellService))) {
        return ((com.dsh.perf.root.IShellService)iin);
      }
      return new com.dsh.perf.root.IShellService.Stub.Proxy(obj);
    }
    @Override public android.os.IBinder asBinder()
    {
      return this;
    }
    @Override public boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags) throws android.os.RemoteException
    {
      java.lang.String descriptor = DESCRIPTOR;
      switch (code)
      {
        case INTERFACE_TRANSACTION:
        {
          reply.writeString(descriptor);
          return true;
        }
        case TRANSACTION_destroy:
        {
          data.enforceInterface(descriptor);
          this.destroy();
          reply.writeNoException();
          return true;
        }
        case TRANSACTION_readCpuStat:
        {
          data.enforceInterface(descriptor);
          java.lang.String _result = this.readCpuStat();
          reply.writeNoException();
          reply.writeString(_result);
          return true;
        }
        case TRANSACTION_readGpuBusy:
        {
          data.enforceInterface(descriptor);
          java.lang.String _result = this.readGpuBusy();
          reply.writeNoException();
          reply.writeString(_result);
          return true;
        }
        case TRANSACTION_readGpuModel:
        {
          data.enforceInterface(descriptor);
          java.lang.String _result = this.readGpuModel();
          reply.writeNoException();
          reply.writeString(_result);
          return true;
        }
        case TRANSACTION_readThermal:
        {
          data.enforceInterface(descriptor);
          java.lang.String _result = this.readThermal();
          reply.writeNoException();
          reply.writeString(_result);
          return true;
        }
        case TRANSACTION_probeRoot:
        {
          data.enforceInterface(descriptor);
          java.lang.String _result = this.probeRoot();
          reply.writeNoException();
          reply.writeString(_result);
          return true;
        }
        case TRANSACTION_runRootScript:
        {
          data.enforceInterface(descriptor);
          java.lang.String _arg0;
          _arg0 = data.readString();
          int _arg1;
          _arg1 = data.readInt();
          java.lang.String _result = this.runRootScript(_arg0, _arg1);
          reply.writeNoException();
          reply.writeString(_result);
          return true;
        }
        case TRANSACTION_runShellScript:
        {
          data.enforceInterface(descriptor);
          java.lang.String _arg0;
          _arg0 = data.readString();
          int _arg1;
          _arg1 = data.readInt();
          java.lang.String _result = this.runShellScript(_arg0, _arg1);
          reply.writeNoException();
          reply.writeString(_result);
          return true;
        }
        default:
        {
          return super.onTransact(code, data, reply, flags);
        }
      }
    }
    private static class Proxy implements com.dsh.perf.root.IShellService
    {
      private android.os.IBinder mRemote;
      Proxy(android.os.IBinder remote)
      {
        mRemote = remote;
      }
      @Override public android.os.IBinder asBinder()
      {
        return mRemote;
      }
      public java.lang.String getInterfaceDescriptor()
      {
        return DESCRIPTOR;
      }
      @Override public void destroy() throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          boolean _status = mRemote.transact(Stub.TRANSACTION_destroy, _data, _reply, 0);
          if (!_status && getDefaultImpl() != null) {
            getDefaultImpl().destroy();
            return;
          }
          _reply.readException();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
      }
      @Override public java.lang.String readCpuStat() throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        java.lang.String _result;
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          boolean _status = mRemote.transact(Stub.TRANSACTION_readCpuStat, _data, _reply, 0);
          if (!_status && getDefaultImpl() != null) {
            return getDefaultImpl().readCpuStat();
          }
          _reply.readException();
          _result = _reply.readString();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
        return _result;
      }
      @Override public java.lang.String readGpuBusy() throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        java.lang.String _result;
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          boolean _status = mRemote.transact(Stub.TRANSACTION_readGpuBusy, _data, _reply, 0);
          if (!_status && getDefaultImpl() != null) {
            return getDefaultImpl().readGpuBusy();
          }
          _reply.readException();
          _result = _reply.readString();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
        return _result;
      }
      @Override public java.lang.String readGpuModel() throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        java.lang.String _result;
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          boolean _status = mRemote.transact(Stub.TRANSACTION_readGpuModel, _data, _reply, 0);
          if (!_status && getDefaultImpl() != null) {
            return getDefaultImpl().readGpuModel();
          }
          _reply.readException();
          _result = _reply.readString();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
        return _result;
      }
      @Override public java.lang.String readThermal() throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        java.lang.String _result;
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          boolean _status = mRemote.transact(Stub.TRANSACTION_readThermal, _data, _reply, 0);
          if (!_status && getDefaultImpl() != null) {
            return getDefaultImpl().readThermal();
          }
          _reply.readException();
          _result = _reply.readString();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
        return _result;
      }
      @Override public java.lang.String probeRoot() throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        java.lang.String _result;
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          boolean _status = mRemote.transact(Stub.TRANSACTION_probeRoot, _data, _reply, 0);
          if (!_status && getDefaultImpl() != null) {
            return getDefaultImpl().probeRoot();
          }
          _reply.readException();
          _result = _reply.readString();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
        return _result;
      }
      @Override public java.lang.String runRootScript(java.lang.String script, int timeoutMs) throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        java.lang.String _result;
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          _data.writeString(script);
          _data.writeInt(timeoutMs);
          boolean _status = mRemote.transact(Stub.TRANSACTION_runRootScript, _data, _reply, 0);
          if (!_status && getDefaultImpl() != null) {
            return getDefaultImpl().runRootScript(script, timeoutMs);
          }
          _reply.readException();
          _result = _reply.readString();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
        return _result;
      }
      @Override public java.lang.String runShellScript(java.lang.String script, int timeoutMs) throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        java.lang.String _result;
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          _data.writeString(script);
          _data.writeInt(timeoutMs);
          boolean _status = mRemote.transact(Stub.TRANSACTION_runShellScript, _data, _reply, 0);
          if (!_status && getDefaultImpl() != null) {
            return getDefaultImpl().runShellScript(script, timeoutMs);
          }
          _reply.readException();
          _result = _reply.readString();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
        return _result;
      }
      public static com.dsh.perf.root.IShellService sDefaultImpl;
    }
    static final int TRANSACTION_destroy = (android.os.IBinder.FIRST_CALL_TRANSACTION + 16777114);
    static final int TRANSACTION_readCpuStat = (android.os.IBinder.FIRST_CALL_TRANSACTION + 1);
    static final int TRANSACTION_readGpuBusy = (android.os.IBinder.FIRST_CALL_TRANSACTION + 2);
    static final int TRANSACTION_readGpuModel = (android.os.IBinder.FIRST_CALL_TRANSACTION + 3);
    static final int TRANSACTION_readThermal = (android.os.IBinder.FIRST_CALL_TRANSACTION + 4);
    static final int TRANSACTION_probeRoot = (android.os.IBinder.FIRST_CALL_TRANSACTION + 5);
    static final int TRANSACTION_runRootScript = (android.os.IBinder.FIRST_CALL_TRANSACTION + 6);
    static final int TRANSACTION_runShellScript = (android.os.IBinder.FIRST_CALL_TRANSACTION + 7);
    public static boolean setDefaultImpl(com.dsh.perf.root.IShellService impl) {
      if (Stub.Proxy.sDefaultImpl == null && impl != null) {
        Stub.Proxy.sDefaultImpl = impl;
        return true;
      }
      return false;
    }
    public static com.dsh.perf.root.IShellService getDefaultImpl() {
      return Stub.Proxy.sDefaultImpl;
    }
  }
  public void destroy() throws android.os.RemoteException;
  public java.lang.String readCpuStat() throws android.os.RemoteException;
  public java.lang.String readGpuBusy() throws android.os.RemoteException;
  public java.lang.String readGpuModel() throws android.os.RemoteException;
  public java.lang.String readThermal() throws android.os.RemoteException;
  public java.lang.String probeRoot() throws android.os.RemoteException;
  public java.lang.String runRootScript(java.lang.String script, int timeoutMs) throws android.os.RemoteException;
  public java.lang.String runShellScript(java.lang.String script, int timeoutMs) throws android.os.RemoteException;
}
